package com.wallrunner.server.support;

import org.springframework.http.HttpHeaders;
import org.springframework.web.socket.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.security.Principal;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

public class RecordingWebSocketSession implements WebSocketSession {
    private final String id;
    public final List<String> sentMessages = new CopyOnWriteArrayList<>();
    private volatile boolean open = true;

    public RecordingWebSocketSession(String id) { this.id = id; }

    public List<String> receivedOfType(String type) {
        List<String> out = new ArrayList<>();
        for (String raw : sentMessages) {
            if (raw.contains("\"type\":\"" + type + "\"")) out.add(raw);
        }
        return out;
    }

    public String lastMessage() { return sentMessages.isEmpty() ? null : sentMessages.get(sentMessages.size() - 1); }

    @Override public String getId() { return id; }
    @Override public URI getUri() { return URI.create("ws://localhost/ws/game"); }
    @Override public HttpHeaders getHandshakeHeaders() { return new HttpHeaders(); }
    @Override public Map<String, Object> getAttributes() { return new HashMap<>(); }
    @Override public Principal getPrincipal() { return null; }
    @Override public InetSocketAddress getLocalAddress() { return null; }
    @Override public InetSocketAddress getRemoteAddress() { return null; }
    @Override public String getAcceptedProtocol() { return null; }
    @Override public void setTextMessageSizeLimit(int messageSize) {}
    @Override public int getTextMessageSizeLimit() { return 65536; }
    @Override public void setBinaryMessageSizeLimit(int messageSize) {}
    @Override public int getBinaryMessageSizeLimit() { return 65536; }
    @Override public List<WebSocketExtension> getExtensions() { return List.of(); }
    @Override public void sendMessage(WebSocketMessage<?> message) throws IOException {
        if (!open) throw new IOException("Session closed");
        if (message instanceof TextMessage tm) sentMessages.add(tm.getPayload());
    }
    @Override public boolean isOpen() { return open; }
    @Override public void close() { open = false; }
    @Override public void close(CloseStatus status) { open = false; }
}
