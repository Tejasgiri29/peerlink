package com.peerlink.network;

import com.peerlink.chat.Message;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public final class PeerServer implements AutoCloseable {

    private final ServerSocket serverSocket;
    private final String myUsername;
    private final Map<String, SocketTransport> connections = new ConcurrentHashMap<>();
    private final Map<String, Thread> readers = new ConcurrentHashMap<>();
    private final Consumer<Message> onMessage;
    private final BiConsumer<String, Boolean> onPeerStatusChange;
    private volatile boolean running = true;

    public PeerServer(int port, String myUsername,
                      Consumer<Message> onMessage,
                      BiConsumer<String, Boolean> onPeerStatusChange) throws IOException {
        this.serverSocket = new ServerSocket(port);
        this.myUsername = myUsername;
        this.onMessage = onMessage;
        this.onPeerStatusChange = onPeerStatusChange;
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    public void start() {
        Thread acceptor = new Thread(this::acceptLoop, "peerlink-acceptor");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public void connect(String host, int port, String myUsername) throws IOException {
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), 5_000);
        SocketTransport t = new SocketTransport(socket);
        t.send("HELLO\t" + myUsername);
        register(t);
    }

    public boolean sendTo(String peerName, Message message) {
        SocketTransport t = connections.get(peerName);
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
        return connections.containsKey(peerName);
    }

    public Set<String> connectedPeers() {
        return Set.copyOf(connections.keySet());
    }

    public void disconnectPeer(String peerName) {
        SocketTransport t = connections.remove(peerName);
        if (t != null) {
            try { t.close(); } catch (IOException ignored) {}
            readers.remove(peerName);
            if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, false);
        }
    }

    public void disconnectAll() {
        for (String name : connections.keySet()) {
            disconnectPeer(name);
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket client = serverSocket.accept();
                SocketTransport t = new SocketTransport(client);
                t.send("HELLO\t" + myUsername);   // accept side announces itself
                register(t);
            } catch (IOException e) {
                if (running) System.err.println("[server] accept failed: " + e.getMessage());
            }
        }
    }

    private void register(SocketTransport t) {
        Thread reader = new Thread(() -> readLoop(t), "peerlink-reader");
        reader.setDaemon(true);
        reader.start();
    }

    private void readLoop(SocketTransport t) {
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

            SocketTransport old = connections.put(peerName, t);
            if (old != null && old != t) {
                try { old.close(); } catch (IOException ignored) {}
            }
            readers.put(peerName, Thread.currentThread());
            if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, true);

            String line;
            while ((line = t.receive()) != null) {
                Message m;
                try {
                    m = Message.parse(line);
                } catch (RuntimeException bad) {
                    System.err.println("[server] bad message from " + peerName + ": " + line);
                    continue;
                }
                if (m.type() == Message.Type.TEXT && onMessage != null) {
                    onMessage.accept(m);
                }
            }
        } catch (IOException e) {
            // peer disconnected
        } finally {
            if (peerName != null) {
                SocketTransport current = connections.get(peerName);
                if (current == t) {
                    connections.remove(peerName, t);
                    readers.remove(peerName);
                    if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, false);
                }
            }
            try { t.close(); } catch (IOException ignored) {}
        }
    }

    private void dropPeer(String peerName, SocketTransport t) {
        connections.remove(peerName, t);
        readers.remove(peerName);
        try { t.close(); } catch (IOException ignored) {}
        if (onPeerStatusChange != null) onPeerStatusChange.accept(peerName, false);
    }

    @Override
    public void close() {
        running = false;
        try { serverSocket.close(); } catch (IOException ignored) {}
        for (SocketTransport t : connections.values()) {
            try { t.close(); } catch (IOException ignored) {}
        }
        connections.clear();
        readers.clear();
    }
}
