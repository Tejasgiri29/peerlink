package com.peerlink;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

import com.peerlink.chat.ChatStore;
import com.peerlink.chat.Message;
import com.peerlink.network.PeerDiscovery;
import com.peerlink.network.PeerServer;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Separator;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

public class Main extends Application {

    private PeerServer server;
    private PeerDiscovery discovery;
    private ChatStore store;

    private final ObservableList<String> onlinePeers = FXCollections.observableArrayList();
    private final ListView<String> contactList = new ListView<>(onlinePeers);

    private final ObservableList<PeerDiscovery.DiscoveredPeer> discoveredPeers =
            FXCollections.observableArrayList();
    private ListView<PeerDiscovery.DiscoveredPeer> discoveredList;

    private final Map<String, StringBuilder> histories = new HashMap<>();
    private final Map<String, String> fingerprints = new HashMap<>();
    private final java.util.Set<String> promptedAsAcceptor = new java.util.HashSet<>();

    private TextArea chatArea;
    private String activePeer = null;

    @Override
    public void start(Stage stage) {

        // Open chat history store
        try {
            Path dir = Paths.get(System.getProperty("user.home"), ".peerlink");
            Files.createDirectories(dir);
            store = new ChatStore(dir.resolve("chat.db"));
            loadHistoryFromStore();
        } catch (Exception ex) {
            System.err.println("[store] failed to open history: " + ex.getMessage());
        }

        TextField usernameField = new TextField();
        usernameField.setPromptText("Your username");

        TextField localPortField = new TextField("50000");
        localPortField.setPromptText("Local port");

        Button startButton = new Button("Start listening");
        Button disconnectAllButton = new Button("Disconnect All");
        Button discoverButton = new Button("Start discovery");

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

        contactList.setPrefWidth(220);
        contactList.setPlaceholder(new Label("No peers online"));
        contactList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(String p, boolean empty) {
                super.updateItem(p, empty);
                if (empty || p == null) {
                    setText(null);
                } else {
                    String fp = fingerprints.get(p);
                    setText(fp == null ? p : p + " [LOCK] " + fp);
                }
            }
        });
        contactList.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            activePeer = newVal;
            renderActiveHistory();
        });

        discoveredList = new ListView<>(discoveredPeers);
        discoveredList.setPrefHeight(120);
        discoveredList.setPlaceholder(new Label("No peers discovered"));
        discoveredList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(PeerDiscovery.DiscoveredPeer p, boolean empty) {
                super.updateItem(p, empty);
                setText(empty || p == null ? null
                        : p.username() + " @ " + p.host() + ":" + p.tcpPort());
            }
        });
        discoveredList.setOnMouseClicked(ev -> {
            PeerDiscovery.DiscoveredPeer p = discoveredList.getSelectionModel().getSelectedItem();
            if (p == null) return;
            peerHostField.setText(p.host());
            peerPortField.setText(String.valueOf(p.tcpPort()));
            status.setText("Filled connection fields for " + p.username());
        });

        startButton.setOnAction(e -> {
            try {
                String myName = usernameField.getText().trim();
                if (myName.isEmpty()) {
                    status.setText("Enter a username first");
                    return;
                }
                int port = Integer.parseInt(localPortField.getText().trim());
                server = new PeerServer(port, myName, this::onInboundMessage, this::onPeerStatusChange, this::onIncomingRequest, this::onActivated);
                server.start();
                status.setText("Listening on " + port + " as " + myName);
            } catch (Exception ex) {
                status.setText("Error: " + ex.getMessage());
            }
        });

        discoverButton.setOnAction(e -> {
            try {
                if (discovery != null) {
                    status.setText("Discovery already running");
                    return;
                }
                String myName = usernameField.getText().trim();
                if (myName.isEmpty()) {
                    status.setText("Enter a username first");
                    return;
                }
                int tcpPort = Integer.parseInt(localPortField.getText().trim());
                discovery = new PeerDiscovery(
                        PeerDiscovery.DEFAULT_DISCOVERY_PORT,
                        tcpPort,
                        myName,
                        (key, peer) -> Platform.runLater(() -> {
                            if (discoveredPeers.stream().noneMatch(x ->
                                    x.host().equals(peer.host()) && x.tcpPort() == peer.tcpPort())) {
                                discoveredPeers.add(peer);
                            }
                        }));
                discovery.start();
                status.setText("Discovery running on UDP " + PeerDiscovery.DEFAULT_DISCOVERY_PORT);
            } catch (Exception ex) {
                status.setText("Discovery error: " + ex.getMessage());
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
                String line = user + ": " + body + "\n";
                appendToHistory(activePeer, line);
                persist(activePeer, user, body);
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
                usernameField, localPortField, startButton, disconnectAllButton, discoverButton);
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
                new Label("Discovered on LAN"),
                discoveredList,
                status,
                new Separator(),
                new Label("Contacts / Chat"),
                chatSplit,
                messageField,
                sendButton
        );
        root.setPadding(new Insets(12));

        stage.setTitle("PeerLink");
        stage.setScene(new Scene(root, 750, 780));
        stage.show();
    }

    private void loadHistoryFromStore() {
        if (store == null) return;
        try {
            for (String peer : store.knownPeers()) {
                StringBuilder sb = new StringBuilder();
                for (ChatStore.StoredMessage m : store.forPeer(peer)) {
                    sb.append(m.sender()).append(": ").append(m.body()).append("\n");
                }
                if (sb.length() > 0) histories.put(peer, sb);
            }
        } catch (Exception ex) {
            System.err.println("[store] load failed: " + ex.getMessage());
        }
    }

    private void persist(String peer, String sender, String body) {
        if (store == null) return;
        try {
            store.append(peer, sender, body);
        } catch (Exception ex) {
            System.err.println("[store] append failed: " + ex.getMessage());
        }
    }

    private void appendToHistory(String peer, String line) {
        histories.computeIfAbsent(peer, k -> new StringBuilder()).append(line);
        if (peer.equals(activePeer) && chatArea != null) {
            chatArea.appendText(line);
        }
    }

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
            appendToHistory(m.sender(), m.sender() + ": " + m.body() + "\n");
            persist(m.sender(), m.sender(), m.body());
        });
    }

    private void onActivated(String peerName, String fingerprint) {
        Platform.runLater(() -> {
            fingerprints.put(peerName, fingerprint);
            contactList.refresh();
            if (promptedAsAcceptor.contains(peerName)) {
                return;
            }
            Alert alert = new Alert(Alert.AlertType.INFORMATION);
            alert.setTitle("Connection secured");
            alert.setHeaderText("Connected to " + peerName + " - encryption active");
            alert.setContentText(
                "Fingerprint: " + fingerprint + "\n\n" +
                "Compare this with the fingerprint shown on " + peerName + "'s screen.\n" +
                "If both match, you are talking directly to " + peerName + ".\n" +
                "If they differ, someone may be intercepting the connection."
            );
            alert.showAndWait();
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
                    appendToHistory(peerName, "--- " + peerName + " went offline ---\n");
                }
            }
        });
    }

    @Override
    public void stop() {
        if (server != null) server.close();
        if (discovery != null) discovery.close();
        if (store != null) {
            try { store.close(); } catch (Exception ignored) {}
        }
    }

    public static void main(String[] args) {
        launch(args);
    }

    private void onIncomingRequest(PeerServer.ConnectionRequest req) {
        Platform.runLater(() -> {
            promptedAsAcceptor.add(req.fromPeer());
            Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
            alert.setTitle("Connection request");
            alert.setHeaderText(req.fromPeer() + " wants to chat with you");
            alert.setContentText(
                "Fingerprint: " + req.fingerprint() + "\n\n" +
                "Confirm this matches the fingerprint shown on " + req.fromPeer() + "'s screen\n" +
                "(out-of-band, e.g. in person or over a phone call), then click Accept.\n\n" +
                "If it doesn't match, click Decline ??? someone may be intercepting the connection."
            );
            ButtonType accept = new ButtonType("Accept", ButtonBar.ButtonData.YES);
            ButtonType decline = new ButtonType("Decline", ButtonBar.ButtonData.NO);
            alert.getButtonTypes().setAll(accept, decline);
            alert.showAndWait().ifPresent(bt -> {
                if (bt == accept) req.accept();
                else req.decline();
            });
        });
    }
}

