package com.peerlink.chat;

import java.util.Objects;

public record Message(Type type, String sender, String body) {

    public enum Type {
        TEXT,
        DISCONNECT
    }

    public static final String PROTOCOL_VERSION = "1";

    public Message {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(sender, "sender");
        Objects.requireNonNull(body, "body");

        if (sender.indexOf('\t') >= 0 || sender.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("sender must not contain tab or newline");
        }
        if (body.indexOf('\t') >= 0 || body.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("body must not contain tab or newline");
        }
    }

    public String serialize() {
        return PROTOCOL_VERSION + "\t" + type.name() + "\t" + sender + "\t" + body;
    }

    public static Message parse(String line) {
        if (line == null) {
            throw new IllegalArgumentException("null line");
        }
        String[] parts = line.split("\t", 4);
        if (parts.length != 4) {
            throw new IllegalArgumentException("malformed message: " + line);
        }
        if (!PROTOCOL_VERSION.equals(parts[0])) {
            throw new IllegalArgumentException("unsupported protocol version: " + parts[0]);
        }
        return new Message(Type.valueOf(parts[1]), parts[2], parts[3]);
    }
}
