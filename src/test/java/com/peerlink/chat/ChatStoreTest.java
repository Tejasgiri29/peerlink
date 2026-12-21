package com.peerlink.chat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ChatStoreTest {

    @Test
    void persistsAndReadsBack(@TempDir Path tmp) throws Exception {
        Path db = tmp.resolve("chat.db");

        try (ChatStore store = new ChatStore(db)) {
            store.append("bob", "alice", "hi bob");
            store.append("bob", "bob", "hi alice");
            store.append("carol", "alice", "different conversation");

            List<ChatStore.StoredMessage> bobMsgs = store.forPeer("bob");
            assertEquals(2, bobMsgs.size());
            assertEquals("alice", bobMsgs.get(0).sender());
            assertEquals("hi bob", bobMsgs.get(0).body());
            assertEquals("bob", bobMsgs.get(1).sender());

            assertEquals(List.of("bob", "carol"), store.knownPeers());
        }

        // Reopen ? data should still be there
        try (ChatStore store = new ChatStore(db)) {
            assertEquals(2, store.forPeer("bob").size());
            assertEquals(1, store.forPeer("carol").size());
            assertEquals(List.of("bob", "carol"), store.knownPeers());
        }
    }

    @Test
    void unknownPeerReturnsEmptyList(@TempDir Path tmp) throws Exception {
        try (ChatStore store = new ChatStore(tmp.resolve("empty.db"))) {
            assertTrue(store.forPeer("nobody").isEmpty());
        }
    }
}
