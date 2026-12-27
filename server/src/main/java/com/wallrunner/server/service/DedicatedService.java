package com.wallrunner.server.service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.WebSocketSession;

import com.wallrunner.protocol.ProtocolCodec;
import com.wallrunner.protocol.message.PingMessage;
import com.wallrunner.protocol.message.StateMessage;
import com.wallrunner.server.ws.WebSocketSender;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.snapshot.GameSnapshot;

/**
 * 公共服务器模式（Dedicated）门面与调度入口。
 * 状态与房间逻辑封装在 DedicatedRoom，定时推进由 SimulationRunner 门卫执行。
 */
@Service
public class DedicatedService implements IDedicatedService, DisposableBean {

    private static final Logger LOG = LoggerFactory.getLogger(DedicatedService.class);
    private static final int DEFAULT_QUEUE_CAPACITY = 256;

    private final RoomManager roomManager;
    private final SessionManager sessionManager;
    private final ProtocolCodec protocolCodec = new ProtocolCodec();
    private final com.fasterxml.jackson.databind.ObjectMapper domainMapper = new com.fasterxml.jackson.databind.ObjectMapper();
    private final Map<String, DedicatedRoom> rooms = new ConcurrentHashMap<>();
    private final SimulationRunner runner = new SimulationRunner();

    private final String mainRoomId;
    private final int broadcastEveryTicks;
    private final long pingWarningMs;
    private final long pingOfflineMs;
    private final long tickMs;
    private final int inputQueueCapacity;
    private volatile boolean closed;

    @Autowired
    public DedicatedService(RoomManager roomManager, SessionManager sessionManager,
                            @Value("${dedicated.room-id:DEDICATED-MAIN}") String mainRoomId,
                            @Value("${dedicated.broadcast-every-ticks:2}") int broadcastEveryTicks,
                            @Value("${dedicated.ping-warning-ms:8000}") long pingWarningMs,
                            @Value("${dedicated.ping-offline-ms:15000}") long pingOfflineMs,
                            @Value("${dedicated.tick-ms:8}") long tickMs) {
        this(roomManager, sessionManager, mainRoomId, broadcastEveryTicks, pingWarningMs, pingOfflineMs,
                tickMs, DEFAULT_QUEUE_CAPACITY);
    }

    public DedicatedService(RoomManager roomManager, SessionManager sessionManager,
                            String mainRoomId, int broadcastEveryTicks,
                            long pingWarningMs, long pingOfflineMs) {
        this(roomManager, sessionManager, mainRoomId, broadcastEveryTicks, pingWarningMs, pingOfflineMs,
                8L, DEFAULT_QUEUE_CAPACITY);
    }

    public DedicatedService(RoomManager roomManager, SessionManager sessionManager,
                            String mainRoomId, int broadcastEveryTicks,
                            long pingWarningMs, long pingOfflineMs, long tickMs, int inputQueueCapacity) {
        this.roomManager = roomManager;
        this.sessionManager = sessionManager;
        this.mainRoomId = mainRoomId;
        this.broadcastEveryTicks = Math.max(1, broadcastEveryTicks);
        this.pingWarningMs = pingWarningMs;
        this.pingOfflineMs = pingOfflineMs;
        this.tickMs = tickMs > 0 ? tickMs : 8L;
        this.inputQueueCapacity = inputQueueCapacity;
    }

    @Override
    public synchronized String getOrCreateRoom() {
        if (closed) throw new IllegalStateException("DedicatedService is closed");
        ensureRoom(mainRoomId);
        return mainRoomId;
    }

    private synchronized DedicatedRoom ensureRoom(String roomId) {
        DedicatedRoom existing = rooms.get(roomId);
        if (existing != null) return existing;
        if (!roomManager.isRoomExists(roomId)) roomManager.createRoom(roomId, "SERVER");
        GameState shared = roomManager.getRoom(roomId);
        DedicatedRoom room = new DedicatedRoom(roomId, shared, System.nanoTime(), tickMs,
                broadcastEveryTicks, pingWarningMs, pingOfflineMs, inputQueueCapacity,
                this::broadcastState, this::sendPingToPlayer);
        rooms.put(roomId, room);
        return room;
    }

    public DedicatedRoom getDedicatedRoom(String roomId) {
        return roomId != null ? rooms.get(roomId) : null;
    }

    @Override
    public boolean hasRoom(String roomId) {
        return roomId != null && rooms.containsKey(roomId);
    }

    @Override
    public boolean isRoomActive(String roomId) {
        DedicatedRoom room = rooms.get(roomId);
        return room != null && room.isActive();
    }

    @Override
    public void join(String roomId, Player player, WebSocketSession session) {
        if (player == null || session == null || closed) return;
        DedicatedRoom room = ensureRoom(roomId);
        room.join(player);
        sessionManager.bindRoom(session.getId(), roomId);
    }

    @Override
    public void startGame(String roomId) {
        DedicatedRoom room = rooms.get(roomId);
        if (room != null) room.startGame();
    }

    @Override
    public void handleInput(String roomId, String playerId, String action) {
        handleInput(roomId, playerId, action, 0L);
    }

    @Override
    public void handleInput(String roomId, String playerId, String action, long sequence) {
        DedicatedRoom room = rooms.get(roomId);
        if (room != null) room.submitInput(playerId, action, sequence);
    }

    public void leavePlayer(String roomId, String playerId) {
        DedicatedRoom room = rooms.get(roomId);
        if (room != null) room.leave(playerId);
    }

    @Override
    public boolean isRoomMember(String roomId, String playerId) {
        DedicatedRoom room = rooms.get(roomId);
        return room != null && room.isMember(playerId);
    }

    public boolean isPlayerDisconnected(String roomId, String playerId) {
        DedicatedRoom room = rooms.get(roomId);
        return room != null && room.isPlayerDisconnected(playerId);
    }

    @Scheduled(fixedRateString = "${dedicated.tick-ms:8}")
    @Override
    public void tick() {
        tickOnce(System.currentTimeMillis());
    }

    public void tickOnce(long nowMillis) {
        if (closed) return;
        runner.runOnce(() -> {
            for (DedicatedRoom room : rooms.values().toArray(DedicatedRoom[]::new)) {
                room.tick(nowMillis);
            }
        });
    }

    public void updateHeartbeat(String roomId, String playerId, boolean pong) {
        DedicatedRoom room = rooms.get(roomId);
        if (room != null) room.updateHeartbeat(playerId, pong);
    }

    public long getDroppedInputCount(String roomId) {
        DedicatedRoom room = rooms.get(roomId);
        return room != null ? room.getSimulation().getDroppedInputCount() : 0L;
    }

    public int getQueuedInputCount(String roomId) {
        DedicatedRoom room = rooms.get(roomId);
        return room != null ? room.getSimulation().getPendingCommandCount() : 0;
    }

    public SimulationRunner getRunner() { return runner; }

    @Override
    public GameState getGameState() {
        return getSnapshot(mainRoomId).toGameState();
    }

    public GameSnapshot getSnapshot(String roomId) {
        DedicatedRoom room = rooms.get(roomId);
        return room != null ? room.getSnapshot() : new GameSnapshot(0L, Map.of(), java.util.List.of(),
                "menu", 0, 0, 0, 0, 5.0, 10, 0, java.util.List.of(), java.util.List.of(), 1, 0, 0);
    }

    private void broadcastState(String roomId, GameSnapshot snapshot, Map<String, Long> inputAcks) {
        try {
            String payloadJson = domainMapper.writeValueAsString(snapshot.toGameState());
            StateMessage msg = new StateMessage(payloadJson, snapshot.tick(), inputAcks, roomId, System.currentTimeMillis());
            String json = protocolCodec.encode(msg);
            for (WebSocketSession s : sessionManager.getAllSessions().values()) {
                if (roomId.equals(sessionManager.getRoomId(s.getId())) && s.isOpen()) {
                    WebSocketSender.send(s, json);
                }
            }
        } catch (Exception e) {
            LOG.warn("[Dedicated] Broadcast failed for room {}: {}", roomId, e.getMessage());
        }
    }



    private void sendPingToPlayer(String roomId, String playerId) {
        WebSocketSession target = sessionManager.getSessionForPlayer(roomId, playerId);
        if (target == null || !target.isOpen()) return;
        String json = protocolCodec.encode(new PingMessage(null, playerId, roomId, System.currentTimeMillis()));
        WebSocketSender.send(target, json);
    }

    @Override
    public void destroy() {
        close();
    }

    public void close() {
        if (closed) return;
        closed = true;
        runner.stop();
        for (DedicatedRoom room : rooms.values()) room.close();
        rooms.clear();
    }
}
