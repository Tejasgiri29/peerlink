package com.peerlink.network;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PeerServerEchoTest {

    @Test
    void echoesALineBack() throws Exception {
        try (PeerServer server = new PeerServer(0)) { // 0 = ephemeral port
            server.start();
            try (PeerClient client = new PeerClient("127.0.0.1", server.port())) {
                client.sendLine("hello");
                assertEquals("hello", client.receiveLine());
            }
        }
    }

    @Test
    void echoesMultipleLinesInOrder() throws Exception {
        try (PeerServer server = new PeerServer(0)) {
            server.start();
            try (PeerClient client = new PeerClient("127.0.0.1", server.port())) {
                client.sendLine("one");
                client.sendLine("two");
                client.sendLine("three");
                assertEquals("one", client.receiveLine());
                assertEquals("two", client.receiveLine());
                assertEquals("three", client.receiveLine());
            }
        }
    }
}
