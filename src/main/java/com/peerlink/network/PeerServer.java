package com.peerlink.network;

import com.peerlink.chat.Message;
import com.peerlink.security.Encryption;
import com.peerlink.security.KeyExchange;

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
 * TCP server with ECDH key exchange, fingerprint verification, and AES-GCM transport.
 *
 * Handshake:
 *   1. Both sides send HELLO\t<username>\t<base64-pubkey>.
 *   2. Both sides derive ECDH shared key and compute the same fingerprint.
 *   3. Accepting side sends REQUEST\t<username>\t<fingerprint>.
 *   4. Accepting side's UI shows the fingerprint in the dialog.
 *      Both humans compare fingerprints out-of-band (in person, phone call, etc.).
 *   5. Accepting side sends ACCEPT or DECLINE.
 *   6. Initiating side already accepted (clicked Connect); it receives ACCEPT/DECLINE.
 *   7. Both sides enter ACTIVE state and messages flow encrypted as ENC\t<base64>.
 */
public final class PeerServer implements AutoCloseable {

    private enum State { PENDING, ACTIVE, CLOSED }

    private final ServerSocket serverSocket;
    private final String myUsername;
    private final Map<String, SocketTransport> transports = new ConcurrentHashMap<>();
    private final Map<String, Encryption> encryptions = new ConcurrentHashMap<>();
    private final Map<String, State> states = new ConcurrentHashMap<>();
    private final Map<String, Thread> readers = new ConcurrentHashMap<>();
    private final Consumer<Message> onMessage;
    private final BiConsumer<String, Boolean> onPeerStatusChange;
    private final Consumer<ConnectionRequest> onIncomingRequest;
    /** Called on BOTH sides once a connection is ACTIVE. Args: (peerName, fingerprint). */
    private final BiConsumer<String, String> onActivated;
    private volatile boolean running = true;

    public static final class ConnectionRequest {
        private final String fromPeer;
        private final String fingerprint;
        private final CompletableFuture<Boolean> decision = new CompletableFuture<>();

        ConnectionRequest(String fromPeer, String fingerprint) {
            this.fromPeer = fromPeer;
            this.fingerprint = fingerprint;
        }

        public String fromPeer() { return fromPeer; }
        public String fingerprint() { return fingerprint; }
        public void accept()  { decision.complete(true); }
        public void decline() { decision.complete(false); }

        boolean waitForDecision() {
            try { return decision.get(120, TimeUnit.SECONDS); }
            catch (TimeoutException e) { return false; }
            catch (Exception e) { return false; }
        }
    }

    public PeerServer(int port, String myUsername,
                      Consumer<Message> onMessage,
                      BiConsumer<String, Boolean> onPeerStatusChange,
                      Consumer<ConnectionRequest> onIncomingRequest) throws IOException {
        this(port, myUsername, onMessage, onPeerStatusChange, onIncomingRequest, null);
    }

    public PeerServer(int port, String myUsername,
                      Consumer<Message> onMessage,
                      BiConsumer<String, Boolean> onPeerStatusChange,
                      Consumer<ConnectionRequest> onIncomingRequest,
                      BiConsumer<String, String> onActivated) throws IOException {
        this.serverSocket = new ServerSocket(port);
        this.myUsername = myUsername;
        this.onMessage = onMessage;
        this.onPeerStatusChange = onPeerStatusChange;
        this.onIncomingRequest = onIncomingRequest;
        this.onActivated = onActivated;
    }

    public int port() { return serverSocket.getLocalPort(); }

    public void start() {
        Thread acceptor = new Thread(this::acceptLoop, "peerlink-acceptor");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public void connect(String host, int port, String myUsername) throws IOException {
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), 5_000);
        SocketTransport t = new SocketTransport(socket);
        // Send HELLO with our public key; we'll derive the key when the peer's HELLO arrives
        KeyExchange kex;
        try {
            kex = new KeyExchange();
        } catch (Exception e) {
            throw new IOException("Failed to generate ECDH keypair", e);
        }
        t.send("HELLO\t" + myUsername + "\t" + kex.publicKeyBase64());
        registerWithKeyExchange(t, kex, false); // false = initiating side
    }

    public boolean sendTo(String peerName, Message message) {
        if (states.get(peerName) != State.ACTIVE) return false;
        SocketTransport t = transports.get(peerName);
        Encryption enc = encryptions.get(peerName);
        if (t == null || enc == null) return false;
        try {
            String ct = enc.encrypt(message.serialize());
            t.send("ENC\t" + ct);
            return true;
        } catch (Exception e) {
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
        encryptions.remove(peerName);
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
                KeyExchange kex;
                try {
                    kex = new KeyExchange();
                } catch (Exception e) {
                    System.err.println("[server] KeyExchange failed: " + e.getMessage());
                    try { t.close(); } catch (IOException ignored) {}
                    continue;
                }
                t.send("HELLO\t" + myUsername + "\t" + kex.publicKeyBase64());
                registerWithKeyExchange(t, kex, true); // true = accepting side
            } catch (IOException e) {
                if (running) System.err.println("[server] accept failed: " + e.getMessage());
            }
        }
    }

    private void registerWithKeyExchange(SocketTransport t, KeyExchange kex, boolean acceptingSide) {
        Thread reader = new Thread(
                () -> handshakeAndRead(t, kex, acceptingSide),
                acceptingSide ? "peerlink-accept-reader" : "peerlink-init-reader");
        reader.setDaemon(true);
        reader.start();
    }

    private void handshakeAndRead(SocketTransport t, KeyExchange kex, boolean acceptingSide) {
        String peerName = null;
        try {
            // 1. Read peer's HELLO with their public key
            String first = t.receive();
            if (first == null) return;
            String[] hello = first.split("\t", 3);
            if (hello.length != 3 || !"HELLO".equals(hello[0])) {
                System.err.println("[server] expected HELLO with key, got: " + first);
                return;
            }
            peerName = hello[1].trim();
            String peerPubKey = hello[2].trim();
            if (peerName.isEmpty()) return;

            // 2. Derive shared key + fingerprint
            kex.deriveKey(peerPubKey);
            String fingerprint = kex.fingerprint(peerPubKey);
            Encryption enc = new Encryption(kex.derivedKey());

            transports.put(peerName, t);
            states.put(peerName, State.PENDING);
            encryptions.put(peerName, enc);
            readers.put(peerName, Thread.currentThread());

            if (acceptingSide) {
                // 3. Accepting side: send REQUEST with fingerprint, then ask the human
                t.send("REQUEST\t" + myUsername + "\t" + fingerprint);

                ConnectionRequest req = new ConnectionRequest(peerName, fingerprint);
                if (onIncomingRequest != null) onIncomingRequest.accept(req);
                boolean accepted = req.waitForDecision();

                if (!accepted) {
                    t.send("DECLINE\t" + myUsername);
                    cleanupPeer(peerName, t);
                    return;
                }
                t.send("ACCEPT\t" + myUsername);

                // Wait for peer's ACCEPT (they were the initiator, auto-accepted)
                String reply = t.receive();
                if (reply == null) { cleanupPeer(peerName, t); return; }
                String[] rp = reply.split("\t", 2);
                if (rp.length != 2 || !"ACCEPT".equals(rp[0])) {
                    System.err.println("[server] expected ACCEPT, got: " + reply);
                    cleanupPeer(peerName, t);
                    return;
                }
            } else {
                // Initiating side: wait for REQUEST
                String reqLine = t.receive();
                if (reqLine == null) { cleanupPeer(peerName, t); return; }
                String[] rp = reqLine.split("\t", 3);
                if (rp.length != 3 || !"REQUEST".equals(rp[0])) {
                    System.err.println("[server] expected REQUEST, got: " + reqLine);
                    cleanupPeer(peerName, t);
                    return;
                }
                // Initiator already consented; send ACCEPT
                t.send("ACCEPT\t" + myUsername);

                String reply = t.receive();
                if (reply == null) { cleanupPeer(peerName, t); return; }
                String[] rr = reply.split("\t", 2);
                if (rr.length != 2 || !"ACCEPT".equals(rr[0])) {
                    System.err.println("[server] peer declined: " + reply);
                    cleanupPeer(peerName, t);
                    return;
                }
            }

            // 4. Both accepted ? activate
            states.put(peerName, State.ACTIVE);
            if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, true);
            if (onActivated != null) onActivated.accept(peerName, fingerprint);

            // 5. Read encrypted messages forever
            String line;
            while ((line = t.receive()) != null) {
                String[] encParts = line.split("\t", 2);
                if (encParts.length != 2 || !"ENC".equals(encParts[0])) {
                    System.err.println("[server] expected ENC, got: " + line.substring(0, Math.min(20, line.length())));
                    continue;
                }
                String plaintext;
                try {
                    plaintext = enc.decrypt(encParts[1]);
                } catch (Exception e) {
                    System.err.println("[server] decrypt failed: " + e.getMessage());
                    continue;
                }
                Message m;
                try {
                    m = Message.parse(plaintext);
                } catch (RuntimeException bad) {
                    System.err.println("[server] bad message: " + bad.getMessage());
                    continue;
                }
                if (m.type() == Message.Type.TEXT && onMessage != null) onMessage.accept(m);
            }
        } catch (Exception e) {
            // disconnected or protocol error
        } finally {
            if (peerName != null) {
                SocketTransport current = transports.get(peerName);
                if (current == t) {
                    cleanupPeer(peerName, t);
                }
            }
            try { t.close(); } catch (IOException ignored) {}
        }
    }

    private void cleanupPeer(String peerName, SocketTransport t) {
        transports.remove(peerName, t);
        states.remove(peerName);
        encryptions.remove(peerName);
        readers.remove(peerName);
        if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, false);
        try { t.close(); } catch (IOException ignored) {}
    }

    private void dropPeer(String peerName, SocketTransport t) {
        cleanupPeer(peerName, t);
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
        encryptions.clear();
        readers.clear();
    }
}


