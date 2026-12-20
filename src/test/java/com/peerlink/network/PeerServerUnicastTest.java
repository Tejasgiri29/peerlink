package com.peerlink.network;

import com.peerlink.chat.Message;
import org.junit.jupiter.api.Test;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class PeerServerUnicastTest {

    @Test
    void unicastOnlyReachesTargetPeer() throws Exception {
        try (PeerServer serverC = new PeerServer(0, "carol", null, null)) {
            serverC.start();
            int portC = serverC.port();

            PeerClient a = new PeerClient("127.0.0.1", portC);
            a.sendLine("HELLO\talice");
            PeerClient b = new PeerClient("127.0.0.1", portC);
            b.sendLine("HELLO\tbob");

            assertEquals("HELLO\tcarol", a.receiveLine());
            assertEquals("HELLO\tcarol", b.receiveLine());

            // Give the server a tick to register both peers
            Thread.sleep(200);

            Message m = new Message(Message.Type.TEXT, "carol", "hi alice only");
            assertTrue(serverC.sendTo("alice", m));

            // A receives the message
            assertEquals(m, Message.parse(a.receiveLine()));

            // B must NOT receive anything within a short window.
            // Use a future so a hang turns into a clean failure rather than a stuck test.
            ExecutorService ex = Executors.newSingleThreadExecutor();
            try {
                Future<String> bFuture = ex.submit(() -> b.receiveLine());
                String unexpected = null;
                try {
                    unexpected = bFuture.get(300, TimeUnit.MILLISECONDS);
                } catch (TimeoutException ok) {
                    // expected: B got nothing
                }
                assertNull(unexpected, "B should not have received anything");
            } finally {
                ex.shutdownNow();
            }

            a.close();
            b.close();
        }
    }

    @Test
    void peerStatusChangeFiresOnConnect() throws Exception {
        CountDownLatch connected = new CountDownLatch(1);
        AtomicReference<String> connectedName = new AtomicReference<>();

        try (PeerServer server = new PeerServer(0, "carol", null, (name, online) -> {
            if (online) {
                connectedName.set(name);
                connected.countDown();
            }
        })) {
            server.start();
            PeerClient client = new PeerClient("127.0.0.1", server.port());
            client.sendLine("HELLO\talice");
            assertEquals("HELLO\tcarol", client.receiveLine());
            assertTrue(connected.await(2, TimeUnit.SECONDS));
            assertEquals("alice", connectedName.get());
            client.close();
        }
    }
}
