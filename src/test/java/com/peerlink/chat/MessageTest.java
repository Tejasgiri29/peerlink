package com.peerlink.chat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MessageTest {

    @Test
    void roundtrip() {
        Message original = new Message(Message.Type.TEXT, "alice", "hello world");
        Message parsed = Message.parse(original.serialize());
        assertEquals(original, parsed);
    }

    @Test
    void rejectsTabsInBody() {
        assertThrows(IllegalArgumentException.class,
                () -> new Message(Message.Type.TEXT, "alice", "bad\tbody"));
    }

    @Test
    void rejectsNewlinesInBody() {
        assertThrows(IllegalArgumentException.class,
                () -> new Message(Message.Type.TEXT, "alice", "bad\nbody"));
    }

    @Test
    void rejectsBadVersion() {
        assertThrows(IllegalArgumentException.class,
                () -> Message.parse("2\tTEXT\talice\thi"));
    }

    @Test
    void rejectsMalformedLine() {
        assertThrows(IllegalArgumentException.class, () -> Message.parse("only one field"));
    }
}
