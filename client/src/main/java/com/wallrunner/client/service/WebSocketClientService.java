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

    private final com.wallrunner.client.settings.ClientSettings settings;
    private long latency = 0;
    private volatile String currentRoomId;
    private volatile String myId;
    private String resumePlayerId;
    private String resumeToken;
    private String resumeRoomId;
    private boolean resumeDedicated;
    private java.util.Timer heartbeatTimer;

    private final String clientId = UUID.randomUUID().toString();

    private volatile Consumer<GameState> onStateReceived;
    private volatile Consumer<StateEnvelope> onStateEnvelope;
    private volatile Consumer<Map<String, Object>> onMessage;
    private volatile Consumer<String> onConnectionError;
    private final Object pendingLock = new Object();
    private final ArrayDeque<Map<String, Object>> pendingMessages = new ArrayDeque<>();
    private final AtomicLong lastSeenStateTick = new AtomicLong(0L);

    public record StateEnvelope(GameState state, long tick, Map<String, Long> inputAcks) {}

    /** Spring 主构造器：共享由 SettingsRepository 加载的 ClientSettings，不读取 Preferences。 */
    @org.springframework.beans.factory.annotation.Autowired
    public WebSocketClientService(com.wallrunner.client.settings.ClientSettings settings) {
        this.settings = settings != null ? settings : new com.wallrunner.client.settings.ClientSettings();
    }

    /** 兼容旧的 10 参数直接实例化方式。 */
    public WebSocketClientService(
            String playerName, boolean showFps, boolean soundEnabled, boolean predictionEnabled,
            boolean showNames, double timeBonusInterval, int timeBonusPoints, double strokeWidth,
            String serverAddress, int serverPort) {
        this.settings = new com.wallrunner.client.settings.ClientSettings();
        settings.setPlayerName(playerName);
        settings.setShowFps(showFps);
        settings.setSoundEnabled(soundEnabled);
        settings.setPredictionEnabled(predictionEnabled);
        settings.setShowNames(showNames);
        settings.setTimeBonusInterval(timeBonusInterval);
        settings.setTimeBonusPoints(timeBonusPoints);
        settings.setStrokeWidth(strokeWidth);
        settings.setServerAddress(serverAddress);
        settings.setServerPort(serverPort);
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

    /** 兼容保留：颜色已由 SettingsRepository 加载到 ClientSettings，无需网络服务读取 Preferences。 */
    public void loadSavedColors() { }

    @Override public boolean isConnected() { return connected; }

    @Override public void joinDedicated(String name) {
        boolean useResume = resumeDedicated && resumePlayerId != null && resumeToken != null;
        sendProtocol(new ModeSelectMessage("dedicated", null, null, name, clientId,
                nonEmptyOrNull(settings.getFillColor()), nonEmptyOrNull(settings.getStrokeColor()),
                useResume ? resumePlayerId : null, useResume ? resumeToken : null));
    }

    @Override public void createRoom(String name) { createRoom(name, null); }

    @Override public void createRoom(String name, String customRoomId) {
        sendProtocol(new ModeSelectMessage("relay", "create", nonEmptyOrNull(customRoomId), name, clientId,
                nonEmptyOrNull(settings.getFillColor()), nonEmptyOrNull(settings.getStrokeColor())));
    }

    @Override public void joinRoom(String roomId, String name) {
        boolean useResume = !resumeDedicated && roomId != null && roomId.equals(resumeRoomId)
                && resumePlayerId != null && resumeToken != null;
        sendProtocol(new ModeSelectMessage("relay", "join", roomId, name, clientId,
                nonEmptyOrNull(settings.getFillColor()), nonEmptyOrNull(settings.getStrokeColor()),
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

    @Override public String getPlayerName() { return settings.getPlayerName(); }
    @Override public void setPlayerName(String name) { settings.setPlayerName(name); }
    @Override public boolean isShowFps() { return settings.isShowFps(); }
    @Override public void setShowFps(boolean v) { settings.setShowFps(v); }
    @Override public boolean isSoundEnabled() { return settings.isSoundEnabled(); }
    @Override public void setSoundEnabled(boolean v) { settings.setSoundEnabled(v); }
    @Override public boolean isPredictionEnabled() { return settings.isPredictionEnabled(); }
    @Override public void setPredictionEnabled(boolean v) { settings.setPredictionEnabled(v); }
    @Override public boolean isShowNames() { return settings.isShowNames(); }
    @Override public void setShowNames(boolean v) { settings.setShowNames(v); }
    @Override public long getLatency() { return latency; }
    @Override public String getCurrentRoomId() { return currentRoomId; }
    @Override public void setCurrentRoomId(String id) { this.currentRoomId = id; }
    @Override public String getMyId() { return myId; }
    @Override public void setMyId(String id) { this.myId = id; }
    @Override public double getTimeBonusInterval() { return settings.getTimeBonusInterval(); }
    @Override public void setTimeBonusInterval(double v) { settings.setTimeBonusInterval(v); }
    @Override public int getTimeBonusPoints() { return settings.getTimeBonusPoints(); }
    @Override public void setTimeBonusPoints(int v) { settings.setTimeBonusPoints(v); }
    @Override public String getFillColor() { return settings.getFillColor(); }
    @Override public void setFillColor(String v) { settings.setFillColor(v); }
    @Override public String getStrokeColor() { return settings.getStrokeColor(); }
    @Override public void setStrokeColor(String v) { settings.setStrokeColor(v); }
    @Override public double getStrokeWidth() { return settings.getStrokeWidth(); }
    @Override public void setStrokeWidth(double v) { settings.setStrokeWidth(v); }
    @Override public String getServerAddress() { return settings.getServerAddress(); }
    @Override public void setServerAddress(String v) { settings.setServerAddress(v); }
    @Override public int getServerPort() { return settings.getServerPort(); }
    @Override public void setServerPort(int v) { settings.setServerPort(v); }
    @Override public String getServerUrl() { return "ws://" + settings.getServerAddress() + ":" + settings.getServerPort() + "/ws/game"; }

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
