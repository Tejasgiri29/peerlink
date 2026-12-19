package com.peerlink.network;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/**
 * Accepts TCP connections and, for now, echoes every line back.
 * One thread per connection; fine for a handful of peers on a LAN.
 */
public final class PeerServer implements AutoCloseable {

    private final ServerSocket serverSocket;
    private final List<Thread> workers = new ArrayList<>();
    private volatile boolean running = true;

    public PeerServer(int port) throws IOException {
        this.serverSocket = new ServerSocket(port);
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    public void start() {
        Thread acceptor = new Thread(this::acceptLoop, "peerlink-acceptor");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket client = serverSocket.accept();
                System.out.println("[server] accepted " + client.getRemoteSocketAddress());
                Thread worker = new Thread(() -> handle(client), "peerlink-worker");
                worker.setDaemon(true);
                worker.start();
                workers.add(worker);
            } catch (IOException e) {
                if (running) {
                    System.err.println("[server] accept failed: " + e.getMessage());
                }
            }
        }
    }

    private void handle(Socket socket) {
        try (SocketTransport t = new SocketTransport(socket)) {
            String line;
            while ((line = t.receive()) != null) {
                System.out.println("[server] received: " + line);
                t.send(line); // echo
            }
        } catch (IOException e) {
            System.err.println("[server] connection error: " + e.getMessage());
        }
    }

    @Override
    public void close() {
        running = false;
        try {
            serverSocket.close();
        } catch (IOException ignored) {
        }
    }
}
