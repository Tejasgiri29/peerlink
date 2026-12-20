package com.peerlink;

import com.peerlink.chat.Message;
import com.peerlink.network.PeerServer;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;

import java.util.HashMap;
import java.util.Map;

public class Main extends Application {

    private PeerServer server;

    private final ObservableList<String> onlinePeers = FXCollections.observableArrayList();
    private final ListView<String> contactList = new ListView<>(onlinePeers);

    /** Per-contact chat history, kept in memory for the lifetime of the window. */
    private final Map<String, StringBuilder> histories = new HashMap<>();

    private TextArea chatArea;
    private String activePeer = null;

    @Override
    public void start(Stage stage) {

        TextField usernameField = new TextField();
        usernameField.setPromptText("Your username");

        TextField localPortField = new TextField("50000");
        localPortField.setPromptText("Local port");

        Button startButton = new Button("Start listening");
        Button disconnectAllButton = new Button("Disconnect All");

        TextField peerHostField = new TextField("127.0.0.1");
        peerHostField.setPromptText("Peer host");

        TextField peerPortField = new TextField("50001");
        peerPortField.setPromptText("Peer port");

        Button connectButton = new Button("Connect to peer");
        Button killSwitchButton = new Button("Disconnect active");

        Label status = new Label("Not started");

        chatArea = new TextArea();
        chatArea.setEditable(false);
        chatArea.setWrapText(true);
        chatArea.setPrefHeight(350);

        TextField messageField = new TextField();
        messageField.setPromptText("Message");
        Button sendButton = new Button("Send");

        contactList.setPrefWidth(160);
        contactList.setPlaceholder(new Label("No peers online"));
        contactList.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            activePeer = newVal;
            renderActiveHistory();
        });

        startButton.setOnAction(e -> {
            try {
                String myName = usernameField.getText().trim();
                if (myName.isEmpty()) {
                    status.setText("Enter a username first");
                    return;
                }
                int port = Integer.parseInt(localPortField.getText().trim());
                server = new PeerServer(port, myName, this::onInboundMessage, this::onPeerStatusChange);
                server.start();
                status.setText("Listening on " + port + " as " + myName);
            } catch (Exception ex) {
                status.setText("Error: " + ex.getMessage());
            }
        });

        connectButton.setOnAction(e -> {
            try {
                if (server == null) {
                    status.setText("Start listening first");
                    return;
                }
                String myName = usernameField.getText().trim();
                if (myName.isEmpty()) {
                    status.setText("Enter a username first");
                    return;
                }
                String host = peerHostField.getText().trim();
                int port = Integer.parseInt(peerPortField.getText().trim());
                server.connect(host, port, myName);
                status.setText("Connected out to " + host + ":" + port);
            } catch (Exception ex) {
                status.setText("Connect failed: " + ex.getMessage());
            }
        });

        sendButton.setOnAction(e -> {
            if (server == null) return;
            if (activePeer == null) {
                status.setText("Select a contact first");
                return;
            }
            String body = messageField.getText();
            String user = usernameField.getText().isBlank()
                    ? "anon" : usernameField.getText().trim();
            if (body.isBlank()) return;

            Message m = new Message(Message.Type.TEXT, user, body);
            boolean sent = server.sendTo(activePeer, m);
            if (sent) {
                appendToHistory(activePeer, user + ": " + body + "\n");
            } else {
                status.setText("Peer " + activePeer + " disconnected");
            }
            messageField.clear();
        });

        killSwitchButton.setOnAction(e -> {
            if (server != null && activePeer != null) {
                server.disconnectPeer(activePeer);
                status.setText("Disconnected from " + activePeer);
            }
        });

        disconnectAllButton.setOnAction(e -> {
            if (server != null) {
                server.disconnectAll();
                status.setText("Disconnected from all peers");
            }
        });

        HBox topBar = new HBox(8,
                usernameField, localPortField, startButton, disconnectAllButton);
        topBar.setPadding(new Insets(4));

        HBox connectBar = new HBox(8,
                peerHostField, peerPortField, connectButton, killSwitchButton);
        connectBar.setPadding(new Insets(4));

        HBox chatSplit = new HBox(8, contactList, chatArea);
        HBox.setHgrow(chatArea, Priority.ALWAYS);

        VBox root = new VBox(8,
                new Label("Identity & Server"),
                topBar,
                new Label("Connect"),
                connectBar,
                status,
                new Separator(),
                new Label("Contacts / Chat"),
                chatSplit,
                messageField,
                sendButton
        );
        root.setPadding(new Insets(12));

        stage.setTitle("PeerLink");
        stage.setScene(new Scene(root, 750, 650));
        stage.show();
    }

    /** Append a line to the in-memory history for a peer, and show it if that peer is active. */
    private void appendToHistory(String peer, String line) {
        histories.computeIfAbsent(peer, k -> new StringBuilder()).append(line);
        if (peer.equals(activePeer) && chatArea != null) {
            chatArea.appendText(line);
        }
    }

    /** Rebuild the TextArea from the selected peer's stored history. */
    private void renderActiveHistory() {
        if (chatArea == null) return;
        chatArea.clear();
        if (activePeer == null) return;
        StringBuilder sb = histories.get(activePeer);
        if (sb != null) {
            chatArea.appendText(sb.toString());
        }
    }

    private void onInboundMessage(Message m) {
        Platform.runLater(() -> {
            // Message goes into the sender's history; shown immediately only if that peer is active.
            appendToHistory(m.sender(), m.sender() + ": " + m.body() + "\n");
        });
    }

    private void onPeerStatusChange(String peerName, boolean online) {
        Platform.runLater(() -> {
            if (online) {
                if (!onlinePeers.contains(peerName)) onlinePeers.add(peerName);
                if (activePeer == null) {
                    contactList.getSelectionModel().select(peerName);
                }
            } else {
                onlinePeers.remove(peerName);
                if (peerName.equals(activePeer)) {
                    // Keep the peer selected so you can still read the history;
                    // just note that they went offline.
                    appendToHistory(peerName, "--- " + peerName + " went offline ---\n");
                }
            }
        });
    }

    @Override
    public void stop() {
        if (server != null) server.close();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
