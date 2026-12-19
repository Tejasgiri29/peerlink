package com.peerlink.chat;

import java.io.IOException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

public final class LoopbackTransport implements Transport {

    private final BlockingQueue<String> incoming;
    private LoopbackTransport outbound;
    private volatile boolean closed = false;

    private LoopbackTransport() {
        this.incoming = new LinkedBlockingQueue<>();
    }

    public static LoopbackTransport[] pair() {
        LoopbackTransport a = new LoopbackTransport();
        LoopbackTransport b = new LoopbackTransport();
        a.outbound = b;
        b.outbound = a;
        return new LoopbackTransport[]{a, b};
    }

    @Override
    public void send(String line) throws IOException {
        if (closed) throw new IOException("transport closed");
        if (outbound == null) throw new IOException("no peer attached");
        outbound.incoming.add(line);
    }

    @Override
    public String receive() throws IOException {
        try {
            return incoming.take();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }

    @Override
    public void close() {
        closed = true;
    }
}
