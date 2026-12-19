package com.peerlink.chat;

import java.io.Closeable;
import java.io.IOException;

public interface Transport extends Closeable {

    void send(String line) throws IOException;

    String receive() throws IOException;

    @Override
    void close() throws IOException;
}
