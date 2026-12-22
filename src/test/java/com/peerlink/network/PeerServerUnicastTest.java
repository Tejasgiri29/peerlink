package com.peerlink.network;

import com.peerlink.chat.Message;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class PeerServerUnicastTest {

    @Test
    void unicastReachesOnlyTarget() throws Exception {
        // Auto-accept all incoming requests for this test (we're testing unicast routing, not the dialog)
        try (PeerServer serverC = new PeerServer(0, "carol", null, null,
                req -> req.accept())) {
            serverC.start();
            int portC = serverC.port();

            // alice connects to carol (alice is initiating)
            PeerClient a = new PeerClient("127.0.0.1", portC);
            a.sendLine("HELLO\talice");
            assertEquals("HELLO\tcarol", a.receiveLine());
            assertEquals("REQUEST\tcarol", a.receiveLine());
            a.sendLine("ACCEPT\talice");
            assertEquals("ACCEPT\tcarol", a.receiveLine());

            // bob connects to carol
            PeerClient b = new PeerClient("127.0.0.1", portC);
            b.sendLine("HELLO\tbob");
            assertEquals("HELLO\tcarol", b.receiveLine());
            assertEquals("REQUEST\tcarol", b.receiveLine());
            b.sendLine("ACCEPT\tbob");
            assertEquals("ACCEPT\tcarol", b.receiveLine());

            Thread.sleep(200);

            // Carol sends a message to alice
            Message m = new Message(Message.Type.TEXT, "carol", "hi alice only");
            assertTrue(serverC.sendTo("alice", m));

            // Alice receives
            assertEquals(m, Message.parse(a.receiveLine()));

            a.close();
            b.close();
        }
    }

    @Test
    void requestDeclineClosesConnection() throws Exception {
        CountDownLatch requestReceived = new CountDownLatch(1);
        AtomicReference<PeerServer.ConnectionRequest> req = new AtomicReference<>();

        // Server auto-declines all requests
        try (PeerServer server = new PeerServer(0, "carol", null, null, r -> {
            req.set(r);
            requestReceived.countDown();
            r.decline();
        })) {
            server.start();
            PeerClient client = new PeerClient("127.0.0.1", server.port());
            client.sendLine("HELLO\talice");
            assertEquals("HELLO\tcarol", client.receiveLine());
            assertEquals("REQUEST\tcarol", client.receiveLine());
            assertTrue(requestReceived.await(2, TimeUnit.SECONDS));
            assertEquals("DECLINE\tcarol", client.receiveLine());
            assertFalse(server.isConnected("alice"));
            client.close();
        }
    }
}
