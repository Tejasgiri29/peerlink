package com.peerlink.chat;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Append-only SQLite log of chat messages.
 *
 * Table: messages(id, ts, peer, sender, body)
 *  - peer   = the remote peer this conversation is with
 *  - sender = who wrote the line (you or the remote peer)
 *
 * Not encrypted. It's a local file in the user's home directory.
 * Stage 6 encrypts traffic, not the DB. If you want at-rest encryption later,
 * derive a key from a user passphrase and encrypt the body before insert.
 */
public final class ChatStore implements AutoCloseable {

    private final Connection connection;

    public ChatStore(Path dbFile) throws SQLException {
        this.connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile);
        try (Statement st = connection.createStatement()) {
            st.executeUpdate("""
                CREATE TABLE IF NOT EXISTS messages (
                    id      INTEGER PRIMARY KEY AUTOINCREMENT,
                    ts      INTEGER NOT NULL,
                    peer    TEXT    NOT NULL,
                    sender  TEXT    NOT NULL,
                    body    TEXT    NOT NULL
                )
                """);
        }
    }

    public void append(String peer, String sender, String body) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO messages (ts, peer, sender, body) VALUES (?, ?, ?, ?)")) {
            ps.setLong(1, Instant.now().toEpochMilli());
            ps.setString(2, peer);
            ps.setString(3, sender);
            ps.setString(4, body);
            ps.executeUpdate();
        }
    }

    /** All messages for a given peer, oldest first. */
    public List<StoredMessage> forPeer(String peer) throws SQLException {
        List<StoredMessage> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT ts, sender, body FROM messages WHERE peer = ? ORDER BY id")) {
            ps.setString(1, peer);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new StoredMessage(
                            Instant.ofEpochMilli(rs.getLong(1)),
                            rs.getString(2),
                            rs.getString(3)));
                }
            }
        }
        return out;
    }

    /** All distinct peers that have any history. */
    public List<String> knownPeers() throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT DISTINCT peer FROM messages ORDER BY peer")) {
            while (rs.next()) out.add(rs.getString(1));
        }
        return out;
    }

    public record StoredMessage(Instant timestamp, String sender, String body) {}

    @Override
    public void close() throws SQLException {
        connection.close();
    }
}
