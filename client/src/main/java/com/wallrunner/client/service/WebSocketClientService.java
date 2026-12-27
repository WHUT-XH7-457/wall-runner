package com.wallrunner.client.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wallrunner.protocol.ProtocolCodec;
import com.wallrunner.protocol.ProtocolException;
import com.wallrunner.protocol.ProtocolLimits;
import com.wallrunner.protocol.ProtocolMessage;
import com.wallrunner.protocol.message.*;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.snapshot.GameSnapshot;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * WebSocket 客户端：负责连接、分片重组、心跳与协议编解码。
 * 本地设置字段仅保留在兼容访问器中，新代码应使用 ClientSettings。
 */
@Service
public class WebSocketClientService implements IWebSocketClient, DisposableBean {

    private final ObjectMapper domainMapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private final ProtocolCodec protocolCodec = new ProtocolCodec();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private volatile WebSocket webSocket;
    private volatile boolean connected = false;

    // 兼容访问器背后的字段（阶段 5 由 ClientSettings 统一承载）
    private String playerName;
    private boolean showFps;
    private boolean soundEnabled;
    private boolean predictionEnabled;
    private boolean showNames;
    private long latency = 0;
    private volatile String currentRoomId;
    private volatile String myId;
    private String resumePlayerId;
    private String resumeToken;
    private String resumeRoomId;
    private boolean resumeDedicated;
    private double timeBonusInterval;
    private int timeBonusPoints;
    private String fillColor = "";
    private String strokeColor = "";
    private double strokeWidth;
    private java.util.Timer heartbeatTimer;

    private String serverAddress;
    private int serverPort;
    private final String clientId = UUID.randomUUID().toString();

    private volatile Consumer<GameState> onStateReceived;
    private volatile Consumer<StateEnvelope> onStateEnvelope;
    private volatile Consumer<Map<String, Object>> onMessage;
    private volatile Consumer<String> onConnectionError;
    private final Object pendingLock = new Object();
    private final ArrayDeque<Map<String, Object>> pendingMessages = new ArrayDeque<>();
    private final AtomicLong lastSeenStateTick = new AtomicLong(0L);

    public record StateEnvelope(GameState state, long tick, Map<String, Long> inputAcks) {}

    public WebSocketClientService(
            @Value("${client.default.player-name:玩家}") String playerName,
            @Value("${client.default.show-fps:true}") boolean showFps,
            @Value("${client.default.sound-enabled:true}") boolean soundEnabled,
            @Value("${client.default.prediction-enabled:true}") boolean predictionEnabled,
            @Value("${client.default.show-names:true}") boolean showNames,
            @Value("${client.default.time-bonus-interval:5.0}") double timeBonusInterval,
            @Value("${client.default.time-bonus-points:10}") int timeBonusPoints,
            @Value("${client.default.stroke-width:0.6}") double strokeWidth,
            @Value("${client.server.address:localhost}") String serverAddress,
            @Value("${client.server.port:8080}") int serverPort) {
        this.playerName = playerName;
        this.showFps = showFps;
        this.soundEnabled = soundEnabled;
        this.predictionEnabled = predictionEnabled;
        this.showNames = showNames;
        this.timeBonusInterval = timeBonusInterval;
        this.timeBonusPoints = timeBonusPoints;
        this.strokeWidth = strokeWidth;
        this.serverAddress = serverAddress;
        this.serverPort = serverPort;
    }

    @Override public String getClientId() { return clientId; }
    public void setOnConnectionError(Consumer<String> callback) { this.onConnectionError = callback; }

    public synchronized boolean connect(String uri) {
        if (connected || webSocket != null) disconnect();
        try {
            WebSocket ws = httpClient.newWebSocketBuilder()
                    .buildAsync(URI.create(uri), new WsListener())
                    .join();
            webSocket = ws;
            connected = true;
            startHeartbeat();
            return true;
        } catch (Exception e) {
            connected = false;
            webSocket = null;
            Consumer<String> cb = onConnectionError;
            if (cb != null) cb.accept("无法连接到服务器 " + uri + "，请检查地址是否正确或服务器是否运行。");
            return false;
        }
    }

    @Override
    public void destroy() {
        disconnect();
        httpClient.close();
    }

    @Override
    public synchronized void disconnect() {
        stopHeartbeat();
        connected = false;
        WebSocket ws = webSocket;
        webSocket = null;
        if (ws != null) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "client leave");
            } catch (Exception ignored) {
                // 关闭路径失败无需继续处理，资源引用已释放
            }
        }
        myId = null;
        currentRoomId = null;
        lastSeenStateTick.set(0L);
        clearPendingMessages();
    }

    public void loadSavedColors() {
        java.util.prefs.Preferences prefs = java.util.prefs.Preferences.userNodeForPackage(com.wallrunner.client.controller.SettingsController.class);
        boolean autoColor = prefs.getBoolean("auto_color", true);
        if (!autoColor) {
            String fill = prefs.get("fill_color", "");
            String stroke = prefs.get("stroke_color", "");
            if (fill != null && !fill.isEmpty()) this.fillColor = fill;
            if (stroke != null && !stroke.isEmpty()) this.strokeColor = stroke;
        }
    }

    @Override public boolean isConnected() { return connected; }

    @Override public void joinDedicated(String name) {
        boolean useResume = resumeDedicated && resumePlayerId != null && resumeToken != null;
        sendProtocol(new ModeSelectMessage("dedicated", null, null, name, clientId,
                nonEmptyOrNull(fillColor), nonEmptyOrNull(strokeColor),
                useResume ? resumePlayerId : null, useResume ? resumeToken : null));
    }

    @Override public void createRoom(String name) { createRoom(name, null); }

    @Override public void createRoom(String name, String customRoomId) {
        sendProtocol(new ModeSelectMessage("relay", "create", nonEmptyOrNull(customRoomId), name, clientId,
                nonEmptyOrNull(fillColor), nonEmptyOrNull(strokeColor)));
    }

    @Override public void joinRoom(String roomId, String name) {
        boolean useResume = !resumeDedicated && roomId != null && roomId.equals(resumeRoomId)
                && resumePlayerId != null && resumeToken != null;
        sendProtocol(new ModeSelectMessage("relay", "join", roomId, name, clientId,
                nonEmptyOrNull(fillColor), nonEmptyOrNull(strokeColor),
                useResume ? resumePlayerId : null, useResume ? resumeToken : null));
    }

    private static String nonEmptyOrNull(String s) { return s != null && !s.isEmpty() ? s : null; }

    @Override public void sendInput(String action) { sendInput(action, 0L); }

    @Override
    public void sendInput(String action, long sequence) {
        sendProtocol(new InputMessage(action, myId != null ? myId : clientId,
                sequence > 0 ? sequence : null, System.currentTimeMillis(), currentRoomId));
    }

    @Override
    public void sendPong() {
        sendProtocol(new PongMessage(myId != null ? myId : clientId, currentRoomId, System.currentTimeMillis()));
    }

    @Override
    public void sendDisconnect() {
        sendProtocol(new DisconnectMessage(myId != null ? myId : clientId, currentRoomId, System.currentTimeMillis()));
        clearResumeCredentials();
        disconnect();
    }

    @Override
    public void sendState(GameState state) {
        try {
            sendProtocol(new StateMessage(domainMapper.writeValueAsString(state), null, null, currentRoomId, null));
        } catch (Exception e) {
            System.err.println("[WS Client] Serialize state failed: " + e.getMessage());
        }
    }

    @Override
    public void sendState(GameSnapshot snapshot, Map<String, Long> inputAcks) {
        try {
            sendProtocol(new StateMessage(domainMapper.writeValueAsString(snapshot.toGameState()),
                    snapshot.tick(), inputAcks != null && !inputAcks.isEmpty() ? inputAcks : null, currentRoomId, null));
        } catch (Exception e) {
            System.err.println("[WS Client] Serialize snapshot failed: " + e.getMessage());
        }
    }

    public void sendProtocol(ProtocolMessage message) {
        try {
            sendRaw(protocolCodec.encode(message));
        } catch (ProtocolException e) {
            System.err.println("[WS Client] Refuse invalid outbound message: " + e.safeMessage());
        }
    }

    @Override
    public void send(Map<String, Object> msg) {
        try {
            sendRaw(protocolCodec.encodeLegacyMap(msg));
        } catch (ProtocolException e) {
            System.err.println("[WS Client] Refuse invalid map message: " + e.safeMessage());
        }
    }

    private void sendRaw(String json) {
        WebSocket ws = webSocket;
        if (!connected || ws == null) return;
        try {
            ws.sendText(json, true);
        } catch (Exception e) {
            System.err.println("[WS Client] Send failed: " + e.getMessage());
        }
    }

    @Override public void setOnStateReceived(Consumer<GameState> callback) { this.onStateReceived = callback; }
    public void setOnStateEnvelope(Consumer<StateEnvelope> callback) { this.onStateEnvelope = callback; }

    @Override
    public void setOnMessage(Consumer<Map<String, Object>> callback) {
        this.onMessage = callback;
        if (callback == null) return;
        List<Map<String, Object>> replay;
        synchronized (pendingLock) {
            replay = new ArrayList<>(pendingMessages);
            pendingMessages.clear();
        }
        for (Map<String, Object> msg : replay) callback.accept(msg);
    }

    public void clearPendingMessages() {
        synchronized (pendingLock) { pendingMessages.clear(); }
    }

    private void deliverOrBuffer(Map<String, Object> msg) {
        Consumer<Map<String, Object>> cb = onMessage;
        if (cb != null) {
            cb.accept(msg);
            return;
        }
        synchronized (pendingLock) {
            while (pendingMessages.size() >= 50) pendingMessages.pollFirst();
            pendingMessages.addLast(msg);
        }
    }

    @Override public String getPlayerName() { return playerName; }
    @Override public void setPlayerName(String name) { this.playerName = name != null && !name.isEmpty() ? name : "玩家"; }
    @Override public boolean isShowFps() { return showFps; }
    @Override public void setShowFps(boolean v) { this.showFps = v; }
    @Override public boolean isSoundEnabled() { return soundEnabled; }
    @Override public void setSoundEnabled(boolean v) { this.soundEnabled = v; }
    @Override public boolean isPredictionEnabled() { return predictionEnabled; }
    @Override public void setPredictionEnabled(boolean v) { this.predictionEnabled = v; }
    @Override public boolean isShowNames() { return showNames; }
    @Override public void setShowNames(boolean v) { this.showNames = v; }
    @Override public long getLatency() { return latency; }
    @Override public String getCurrentRoomId() { return currentRoomId; }
    @Override public void setCurrentRoomId(String id) { this.currentRoomId = id; }
    @Override public String getMyId() { return myId; }
    @Override public void setMyId(String id) { this.myId = id; }
    @Override public double getTimeBonusInterval() { return timeBonusInterval; }
    @Override public void setTimeBonusInterval(double v) { this.timeBonusInterval = v > 0 ? v : 5.0; }
    @Override public int getTimeBonusPoints() { return timeBonusPoints; }
    @Override public void setTimeBonusPoints(int v) { this.timeBonusPoints = v >= 0 ? v : 10; }
    @Override public String getFillColor() { return fillColor; }
    @Override public void setFillColor(String v) { this.fillColor = v != null ? v : ""; }
    @Override public String getStrokeColor() { return strokeColor; }
    @Override public void setStrokeColor(String v) { this.strokeColor = v != null ? v : ""; }
    @Override public double getStrokeWidth() { return strokeWidth; }
    @Override public void setStrokeWidth(double v) { this.strokeWidth = v > 0 ? v : 0.6; }
    @Override public String getServerAddress() { return serverAddress; }
    @Override public void setServerAddress(String v) { this.serverAddress = v != null && !v.isEmpty() ? v : "localhost"; }
    @Override public int getServerPort() { return serverPort; }
    @Override public void setServerPort(int v) { this.serverPort = v > 0 && v < 65536 ? v : 8080; }
    @Override public String getServerUrl() { return "ws://" + serverAddress + ":" + serverPort + "/ws/game"; }

    private void startHeartbeat() {
        stopHeartbeat();
        heartbeatTimer = new java.util.Timer("ws-heartbeat", true);
        heartbeatTimer.scheduleAtFixedRate(new java.util.TimerTask() {
            @Override public void run() {
                if (connected) sendProtocol(new PingMessage(clientId, myId, currentRoomId, System.currentTimeMillis()));
            }
        }, 5000, 5000);
    }

    private void stopHeartbeat() {
        if (heartbeatTimer != null) {
            heartbeatTimer.cancel();
            heartbeatTimer = null;
        }
    }

    private void rememberResume(String token, String roomId, boolean dedicated) {
        if (token == null || myId == null) return;
        synchronized (this) {
            resumeToken = token;
            resumePlayerId = myId;
            resumeRoomId = roomId;
            resumeDedicated = dedicated;
        }
    }

    public synchronized void clearResumeCredentials() {
        resumeToken = null;
        resumePlayerId = null;
        resumeRoomId = null;
    }

    private class WsListener implements WebSocket.Listener {
        private final StringBuilder textBuffer = new StringBuilder();

        @Override public void onOpen(WebSocket webSocket) { webSocket.request(1); }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            if (data.length() > ProtocolLimits.MAX_MESSAGE_CHARS
                    || textBuffer.length() + data.length() > ProtocolLimits.MAX_MESSAGE_CHARS) {
                textBuffer.setLength(0);
                webSocket.abort();
                connected = false;
                return null;
            }
            textBuffer.append(data);
            if (last) {
                String fullMessage = textBuffer.toString();
                textBuffer.setLength(0);
                handleFullMessage(fullMessage);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            connected = false;
            Consumer<String> cb = onConnectionError;
            if (cb != null) cb.accept("连接错误: " + error.getMessage());
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            connected = false;
            Consumer<String> cb = onConnectionError;
            if (cb != null && statusCode != WebSocket.NORMAL_CLOSURE) {
                cb.accept("连接已断开 (" + statusCode + "): " + reason);
            }
            return null;
        }

        private void handleFullMessage(String fullMessage) {
            try {
                ProtocolMessage message = protocolCodec.decode(fullMessage);
                if (message instanceof ModeConfirmedMessage m) {
                    if (m.playerId() != null) myId = m.playerId();
                    if (m.roomId() != null) currentRoomId = m.roomId();
                    rememberResume(m.resumeToken(), currentRoomId, true);
                } else if (message instanceof RoomCreatedMessage m) {
                    if (m.roomId() != null) currentRoomId = m.roomId();
                    myId = m.playerId() != null ? m.playerId() : clientId;
                    rememberResume(m.resumeToken(), currentRoomId, false);
                } else if (message instanceof JoinedRoomMessage m) {
                    if (m.roomId() != null) currentRoomId = m.roomId();
                    if (m.playerId() != null) myId = m.playerId();
                    rememberResume(m.resumeToken(), currentRoomId, false);
                }

                if (message.type() == com.wallrunner.protocol.MessageType.PING) {
                    sendPong();
                    return;
                }
                if (message instanceof StateMessage sm) {
                    GameState state = domainMapper.readValue(sm.payload(), GameState.class);
                    long tick;
                    if (sm.tick() != null) {
                        tick = sm.tick();
                        lastSeenStateTick.accumulateAndGet(tick, Math::max);
                    } else {
                        tick = lastSeenStateTick.incrementAndGet();
                    }
                    Consumer<StateEnvelope> envCb = onStateEnvelope;
                    Consumer<GameState> legacyCb = onStateReceived;
                    if (envCb != null) {
                        envCb.accept(new StateEnvelope(state, tick,
                                sm.inputAcks() != null ? sm.inputAcks() : Map.of()));
                    } else if (legacyCb != null) {
                        legacyCb.accept(state);
                    }
                    return;
                }
                deliverOrBuffer(protocolCodec.toLegacyMap(message));
            } catch (ProtocolException e) {
                System.err.println("[WS Client] Protocol message rejected: " + e.code() + " " + e.safeMessage());
            } catch (Exception e) {
                System.err.println("[WS Client] Parse error: " + e.getMessage());
            }
        }
    }
}
