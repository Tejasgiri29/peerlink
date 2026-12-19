package com.peerlink.chat;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class LoopbackTransportTest {

    @Test
    void deliversMessageEndToEnd() throws IOException {
        LoopbackTransport[] pair = LoopbackTransport.pair();
        Message m = new Message(Message.Type.TEXT, "alice", "ping");
        pair[0].send(m.serialize());
        String received = pair[1].receive();
        assertEquals(m, Message.parse(received));
        pair[0].close();
        pair[1].close();
    }

    @Test
    void bidirectional() throws IOException {
        LoopbackTransport[] pair = LoopbackTransport.pair();
        pair[0].send("a->b");
        pair[1].send("b->a");
        assertEquals("a->b", pair[1].receive());
        assertEquals("b->a", pair[0].receive());
    }

    @Test
    void sendAfterCloseThrows() throws IOException {
        LoopbackTransport[] pair = LoopbackTransport.pair();
        pair[0].close();
        assertThrows(IOException.class, () -> pair[0].send("hi"));
    }
}
