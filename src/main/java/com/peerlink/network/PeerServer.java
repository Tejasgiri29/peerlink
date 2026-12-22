package com.peerlink.network;

import com.peerlink.chat.Message;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * TCP server with a request/accept handshake.
 *
 * Handshake:
 *   1. TCP connect (either direction).
 *   2. Both sides send HELLO\t<username>.
 *   3. The accepting side sends REQUEST\t<username> to the initiating side.
 *   4. Accepting side's UI shows a dialog; user clicks Accept or Decline.
 *   5. Accepting side sends ACCEPT or DECLINE.
 *   6. Initiating side receives ACCEPT/DECLINE. It already accepted (clicked Connect).
 *   7. If both sides accept, connection becomes ACTIVE and messages flow.
 *
 * A connection can exist in three states:
 *   PENDING  - handshake in progress
 *   ACTIVE   - both sides accepted
 *   CLOSED   - either side declined or network error
 *
 * Only ACTIVE connections receive messages via sendTo().
 */
public final class PeerServer implements AutoCloseable {

    private enum State { PENDING, ACTIVE, CLOSED }

    private final ServerSocket serverSocket;
    private final String myUsername;
    private final Map<String, SocketTransport> transports = new ConcurrentHashMap<>();
    private final Map<String, State> states = new ConcurrentHashMap<>();
    private final Map<String, Thread> readers = new ConcurrentHashMap<>();
    private final Consumer<Message> onMessage;
    private final BiConsumer<String, Boolean> onPeerStatusChange;
    /** Called when another peer asks to connect. UI shows a dialog and calls accept/decline. */
    private final Consumer<ConnectionRequest> onIncomingRequest;
    private volatile boolean running = true;

    /** A pending incoming connection request. Call accept() or decline() once, from any thread. */
    public static final class ConnectionRequest {
        private final String fromPeer;
        private final CompletableFuture<Boolean> decision = new CompletableFuture<>();

        ConnectionRequest(String fromPeer) { this.fromPeer = fromPeer; }

        public String fromPeer() { return fromPeer; }
        public void accept()  { decision.complete(true); }
        public void decline() { decision.complete(false); }

        /** Waits for the human to decide. Returns true for accept, false for decline/timeout. */
        boolean waitForDecision() {
            try {
                return decision.get(60, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                return false;
            } catch (Exception e) {
                return false;
            }
        }
    }

    public PeerServer(int port, String myUsername,
                      Consumer<Message> onMessage,
                      BiConsumer<String, Boolean> onPeerStatusChange,
                      Consumer<ConnectionRequest> onIncomingRequest) throws IOException {
        this.serverSocket = new ServerSocket(port);
        this.myUsername = myUsername;
        this.onMessage = onMessage;
        this.onPeerStatusChange = onPeerStatusChange;
        this.onIncomingRequest = onIncomingRequest;
    }

    public int port() { return serverSocket.getLocalPort(); }

    public void start() {
        Thread acceptor = new Thread(this::acceptLoop, "peerlink-acceptor");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    /** Connect out to a remote peer. Initiated side is auto-accepted. */
    public void connect(String host, int port, String myUsername) throws IOException {
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), 5_000);
        SocketTransport t = new SocketTransport(socket);
        t.send("HELLO\t" + myUsername);
        registerIncomingSide(t); // we initiated, so no dialog ? we handle the peer's REQUEST directly
    }

    public boolean sendTo(String peerName, Message message) {
        if (states.get(peerName) != State.ACTIVE) return false;
        SocketTransport t = transports.get(peerName);
        if (t == null) return false;
        try {
            t.send(message.serialize());
            return true;
        } catch (IOException e) {
            dropPeer(peerName, t);
            return false;
        }
    }

    public boolean isConnected(String peerName) {
        return states.get(peerName) == State.ACTIVE;
    }

    public Set<String> connectedPeers() {
        return Set.copyOf(transports.keySet());
    }

    public void disconnectPeer(String peerName) {
        SocketTransport t = transports.remove(peerName);
        states.remove(peerName);
        if (t != null) {
            try { t.close(); } catch (IOException ignored) {}
            readers.remove(peerName);
            if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, false);
        }
    }

    public void disconnectAll() {
        for (String name : transports.keySet()) disconnectPeer(name);
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket client = serverSocket.accept();
                SocketTransport t = new SocketTransport(client);
                t.send("HELLO\t" + myUsername);
                registerAcceptingSide(t);
            } catch (IOException e) {
                if (running) System.err.println("[server] accept failed: " + e.getMessage());
            }
        }
    }

    /**
     * Accepting side: we received an inbound TCP connection.
     * Flow: read peer's HELLO ? ask our human (dialog) ? send ACCEPT/DECLINE ? read peer's reply.
     * If peer's request is accepted by both, activate.
     */
    private void registerAcceptingSide(SocketTransport t) {
        Thread reader = new Thread(() -> acceptFlow(t), "peerlink-acceptor-reader");
        reader.setDaemon(true);
        reader.start();
    }

    /**
     * Initiating side: we made the outbound TCP connect.
     * Flow: read peer's HELLO ? wait for peer's REQUEST ? auto-accept (we clicked Connect) ? send ACCEPT ? activate.
     */
    private void registerIncomingSide(SocketTransport t) {
        Thread reader = new Thread(() -> initiateFlow(t), "peerlink-initiator-reader");
        reader.setDaemon(true);
        reader.start();
    }

    private void acceptFlow(SocketTransport t) {
        String peerName = null;
        try {
            String first = t.receive();
            if (first == null) return;
            String[] hello = first.split("\t", 2);
            if (hello.length != 2 || !"HELLO".equals(hello[0])) {
                System.err.println("[server] expected HELLO, got: " + first);
                return;
            }
            peerName = hello[1].trim();
            if (peerName.isEmpty()) return;

            // Register as PENDING
            transports.put(peerName, t);
            states.put(peerName, State.PENDING);
            readers.put(peerName, Thread.currentThread());

            // Send REQUEST to the initiating side
            t.send("REQUEST\t" + myUsername);

            // Ask our human
            ConnectionRequest req = new ConnectionRequest(peerName);
            if (onIncomingRequest != null) onIncomingRequest.accept(req);
            boolean accepted = req.waitForDecision();

            if (!accepted) {
                t.send("DECLINE\t" + myUsername);
                states.put(peerName, State.CLOSED);
                transports.remove(peerName, t);
                try { t.close(); } catch (IOException ignored) {}
                if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, false);
                return;
            }

            t.send("ACCEPT\t" + myUsername);

            // Peer should have already accepted (it initiated). Wait for confirmation.
            String reply = t.receive();
            if (reply == null) {
                transports.remove(peerName, t);
                states.remove(peerName);
                if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, false);
                try { t.close(); } catch (IOException ignored) {}
                return;
            }
            String[] rp = reply.split("\t", 2);
            if (rp.length != 2 || !"ACCEPT".equals(rp[0])) {
                System.err.println("[server] expected ACCEPT, got: " + reply);
                transports.remove(peerName, t);
                states.remove(peerName);
                if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, false);
                try { t.close(); } catch (IOException ignored) {}
                return;
            }

            // Both accepted. Activate.
            states.put(peerName, State.ACTIVE);
            if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, true);

            // Now read chat messages forever
            String line;
            while ((line = t.receive()) != null) {
                Message m;
                try {
                    m = Message.parse(line);
                } catch (RuntimeException bad) {
                    System.err.println("[server] bad message from " + peerName + ": " + line);
                    continue;
                }
                if (m.type() == Message.Type.TEXT && onMessage != null) onMessage.accept(m);
            }
        } catch (IOException e) {
            // disconnected
        } finally {
            if (peerName != null) {
                SocketTransport current = transports.get(peerName);
                if (current == t) {
                    transports.remove(peerName, t);
                    states.remove(peerName);
                    readers.remove(peerName);
                    if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, false);
                }
            }
            try { t.close(); } catch (IOException ignored) {}
        }
    }

    private void initiateFlow(SocketTransport t) {
        String peerName = null;
        try {
            String first = t.receive();
            if (first == null) return;
            String[] hello = first.split("\t", 2);
            if (hello.length != 2 || !"HELLO".equals(hello[0])) {
                System.err.println("[server] expected HELLO (initiator), got: " + first);
                return;
            }
            peerName = hello[1].trim();
            if (peerName.isEmpty()) return;

            // Register as PENDING
            transports.put(peerName, t);
            states.put(peerName, State.PENDING);
            readers.put(peerName, Thread.currentThread());

            // Wait for peer's REQUEST
            String req = t.receive();
            if (req == null) {
                transports.remove(peerName, t);
                states.remove(peerName);
                return;
            }
            String[] rp = req.split("\t", 2);
            if (rp.length != 2 || !"REQUEST".equals(rp[0])) {
                System.err.println("[server] expected REQUEST, got: " + req);
                transports.remove(peerName, t);
                states.remove(peerName);
                return;
            }

            // We initiated, so we already accepted. Send ACCEPT and wait for peer's ACCEPT.
            t.send("ACCEPT\t" + myUsername);

            String reply = t.receive();
            if (reply == null) {
                transports.remove(peerName, t);
                states.remove(peerName);
                return;
            }
            String[] rr = reply.split("\t", 2);
            if (rr.length != 2 || !"ACCEPT".equals(rr[0])) {
                System.err.println("[server] peer declined our connection");
                transports.remove(peerName, t);
                states.remove(peerName);
                try { t.close(); } catch (IOException ignored) {}
                return;
            }

            // Both accepted. Activate.
            states.put(peerName, State.ACTIVE);
            if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, true);

            // Read chat messages forever
            String line;
            while ((line = t.receive()) != null) {
                Message m;
                try {
                    m = Message.parse(line);
                } catch (RuntimeException bad) {
                    System.err.println("[server] bad message from " + peerName + ": " + line);
                    continue;
                }
                if (m.type() == Message.Type.TEXT && onMessage != null) onMessage.accept(m);
            }
        } catch (IOException e) {
            // disconnected
        } finally {
            if (peerName != null) {
                SocketTransport current = transports.get(peerName);
                if (current == t) {
                    transports.remove(peerName, t);
                    states.remove(peerName);
                    readers.remove(peerName);
                    if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, false);
                }
            }
            try { t.close(); } catch (IOException ignored) {}
        }
    }

    private void dropPeer(String peerName, SocketTransport t) {
        transports.remove(peerName, t);
        states.remove(peerName);
        readers.remove(peerName);
        try { t.close(); } catch (IOException ignored) {}
        if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, false);
    }

    @Override
    public void close() {
        running = false;
        try { serverSocket.close(); } catch (IOException ignored) {}
        for (SocketTransport t : transports.values()) {
            try { t.close(); } catch (IOException ignored) {}
        }
        transports.clear();
        states.clear();
        readers.clear();
    }
}
