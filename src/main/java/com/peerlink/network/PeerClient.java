package com.peerlink.network;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Outgoing connection helper. Owns one SocketTransport.
 * Used by tests and (later) by the UI's "Connect to peer" button.
 */
public final class PeerClient implements AutoCloseable {

    private final SocketTransport transport;

    public PeerClient(String host, int port) throws IOException {
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), 5_000);
        this.transport = new SocketTransport(socket);
    }

    public void sendLine(String line) throws IOException {
        transport.send(line);
    }

    public String receiveLine() throws IOException {
        return transport.receive();
    }

    @Override
    public void close() throws IOException {
        transport.close();
    }
}
