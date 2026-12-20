package com.peerlink.network;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * LAN peer discovery via UDP broadcast.
 *
 * Packet format (UTF-8):
 *   PEERLINK \t <username> \t <tcpPort>
 *
 * Same port is used for send and receive. Requires that the port is free
 * (another PeerLink instance on the same machine must use a different port,
 * or bind will fail).
 */
public final class PeerDiscovery implements AutoCloseable {

    public static final int DEFAULT_DISCOVERY_PORT = 50001;
    private static final String MAGIC = "PEERLINK";

    private final int tcpPort;
    private final String username;
    private final DatagramSocket socket;
    private final Map<String, DiscoveredPeer> peers = new ConcurrentHashMap<>();
    private final BiConsumer<String, DiscoveredPeer> onPeer;
    private volatile boolean running = true;

    public record DiscoveredPeer(String username, String host, int tcpPort) {}

    public PeerDiscovery(int discoveryPort, int tcpPort, String username,
                         BiConsumer<String, DiscoveredPeer> onPeer)
            throws SocketException {
        this.tcpPort = tcpPort;
        this.username = username;
        this.onPeer = onPeer;
        this.socket = new DatagramSocket(null);
        this.socket.setReuseAddress(true);
        this.socket.setBroadcast(true);
        this.socket.bind(new java.net.InetSocketAddress(discoveryPort));
    }

    public void start() {
        Thread listener = new Thread(this::listenLoop, "peerlink-discovery-listener");
        listener.setDaemon(true);
        listener.start();

        Thread broadcaster = new Thread(this::broadcastLoop, "peerlink-discovery-broadcaster");
        broadcaster.setDaemon(true);
        broadcaster.start();
    }

    public Map<String, DiscoveredPeer> currentPeers() {
        return Map.copyOf(peers);
    }

    private void listenLoop() {
        byte[] buf = new byte[512];
        while (running) {
            try {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                socket.receive(p);
                String payload = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8);
                String[] parts = payload.split("\t", 3);
                if (parts.length != 3 || !MAGIC.equals(parts[0])) continue;
                String user = parts[1].trim();
                int port;
                try { port = Integer.parseInt(parts[2].trim()); } catch (NumberFormatException e) { continue; }
                if (user.isEmpty() || port <= 0) continue;

                String host = p.getAddress().getHostAddress();
                String key = host + ":" + port;
                DiscoveredPeer peer = new DiscoveredPeer(user, host, port);
                DiscoveredPeer prev = peers.put(key, peer);
                if (prev == null || !prev.username().equals(peer.username())) {
                    if (onPeer != null) onPeer.accept(key, peer);
                }
            } catch (IOException e) {
                if (running) System.err.println("[discovery] " + e.getMessage());
            }
        }
    }

    private void broadcastLoop() {
        String payload = MAGIC + "\t" + username + "\t" + tcpPort;
        byte[] data = payload.getBytes(StandardCharsets.UTF_8);
        while (running) {
            try {
                DatagramPacket p = new DatagramPacket(
                        data, data.length,
                        InetAddress.getByName("255.255.255.255"),
                        socket.getLocalPort());
                socket.send(p);
            } catch (IOException e) {
                if (running) System.err.println("[discovery] send failed: " + e.getMessage());
            }
            try { Thread.sleep(3_000); } catch (InterruptedException e) { return; }
        }
    }

    @Override
    public void close() {
        running = false;
        socket.close();
    }
}
