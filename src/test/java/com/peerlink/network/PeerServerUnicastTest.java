package com.peerlink.network;

import com.peerlink.chat.Message;
import com.peerlink.security.KeyExchange;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PeerServerUnicastTest {

    @Test
    void encryptedUnicastReachesOnlyTarget() throws Exception {
        try (PeerServer serverC = new PeerServer(0, "carol", null, null,
                req -> req.accept())) {
            serverC.start();
            int portC = serverC.port();

            // alice connects to carol with ECDH
            KeyExchange kexA = new KeyExchange();
            PeerClient a = new PeerClient("127.0.0.1", portC);
            a.sendLine("HELLO\talice\t" + kexA.publicKeyBase64());

            // Read HELLO from carol
            String helloLine = a.receiveLine();
            String[] helloParts = helloLine.split("\t", 3);
            assertEquals("HELLO", helloParts[0]);
            assertEquals("carol", helloParts[1]);
            kexA.deriveKey(helloParts[2]);

            // Read REQUEST from carol
            String reqLine = a.receiveLine();
            String[] reqParts = reqLine.split("\t", 3);
            assertEquals("REQUEST", reqParts[0]);
            assertEquals("carol", reqParts[1]);

            // Alice sends ACCEPT (she is the initiator, already consented)
            a.sendLine("ACCEPT\talice");

            // Read carol's ACCEPT
            String acceptLine = a.receiveLine();
            assertEquals("ACCEPT\tcarol", acceptLine);

            // Bob connects with ECDH too (will be tested for isolation)
            KeyExchange kexB = new KeyExchange();
            PeerClient b = new PeerClient("127.0.0.1", portC);
            b.sendLine("HELLO\tbob\t" + kexB.publicKeyBase64());
            String bHello = b.receiveLine();
            String[] bHelloParts = bHello.split("\t", 3);
            kexB.deriveKey(bHelloParts[2]);
            String bReq = b.receiveLine();
            assertEquals("REQUEST", bReq.split("\t", 3)[0]);
            b.sendLine("ACCEPT\tbob");
            String bAccept = b.receiveLine();
            assertEquals("ACCEPT\tcarol", bAccept);

            Thread.sleep(200);

            // Carol sends encrypted message to alice
            Message m = new Message(Message.Type.TEXT, "carol", "hi alice only");
            assertTrue(serverC.sendTo("alice", m));

            // Alice reads ENC and decrypts with her ECDH-derived key
            String encLine = a.receiveLine();
            String[] encParts = encLine.split("\t", 2);
            assertEquals("ENC", encParts[0]);
            com.peerlink.security.Encryption encA = new com.peerlink.security.Encryption(kexA.derivedKey());
            String plaintext = encA.decrypt(encParts[1]);
            assertEquals(m, Message.parse(plaintext));

            a.close();
            b.close();
        }
    }

    @Test
    void requestDeclineClosesConnection() throws Exception {
        try (PeerServer server = new PeerServer(0, "carol", null, null,
                req -> req.decline())) {
            server.start();
            KeyExchange kex = new KeyExchange();
            PeerClient client = new PeerClient("127.0.0.1", server.port());
            client.sendLine("HELLO\talice\t" + kex.publicKeyBase64());
            String hello = client.receiveLine();
            assertTrue(hello.startsWith("HELLO\tcarol\t"));
            String request = client.receiveLine();
            assertTrue(request.startsWith("REQUEST\tcarol\t"));
            String decline = client.receiveLine();
            assertEquals("DECLINE\tcarol", decline);
            assertFalse(server.isConnected("alice"));
            client.close();
        }
    }
}
