package com.wallrunner.server.service;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.event.GameEventBus;
import com.wallrunner.shared.physics.IPhysicsEngine;
import com.wallrunner.shared.physics.PhysicsEngine;

/**
 * 公共服务器模式（Dedicated）调度与广播。
 *
 * 网络线程调用 handleInput 只写入每房间有界队列（容量 256，溢出丢弃最旧未处理输入），
 * 不直接修改玩家实体；tick() 在房间锁内先消费命令队列，再推进该房间独立的 PhysicsEngine。
 */
@Service
public class DedicatedService implements IDedicatedService {

    private static final Logger LOG = LoggerFactory.getLogger(DedicatedService.class);
    private static final Set<String> VALID_INPUT_ACTIONS = Set.of("jump", "start", "respawn", "pause", "resume");
    public static final int DEFAULT_INPUT_QUEUE_CAPACITY = 256;

    private final RoomManager roomManager;
    private final SessionManager sessionManager;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final Map<String, Boolean> activeDedicated = new ConcurrentHashMap<>();
    private final Map<String, IPhysicsEngine> roomEngines = new ConcurrentHashMap<>();
    private final Map<String, ArrayBlockingQueue<PendingInput>> inputQueues = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> droppedInputs = new ConcurrentHashMap<>();
    private final Map<String, Object> roomLocks = new ConcurrentHashMap<>();

    private final String mainRoomId;
    private final int broadcastEveryTicks;
    private final long pingWarningMs;
    private final long pingOfflineMs;
    private final int inputQueueCapacity;

    private record PendingInput(String playerId, String action) {}

    public DedicatedService(RoomManager roomManager, SessionManager sessionManager,
                            @Value("${dedicated.room-id:DEDICATED-MAIN}") String mainRoomId,
                            @Value("${dedicated.broadcast-every-ticks:2}") int broadcastEveryTicks,
                            @Value("${dedicated.ping-warning-ms:8000}") long pingWarningMs,
                            @Value("${dedicated.ping-offline-ms:15000}") long pingOfflineMs) {
        this(roomManager, sessionManager, mainRoomId, broadcastEveryTicks, pingWarningMs, pingOfflineMs,
                DEFAULT_INPUT_QUEUE_CAPACITY);
    }

    public DedicatedService(RoomManager roomManager, SessionManager sessionManager,
                            String mainRoomId, int broadcastEveryTicks,
                            long pingWarningMs, long pingOfflineMs, int inputQueueCapacity) {
        this.roomManager = roomManager;
        this.sessionManager = sessionManager;
        this.mainRoomId = mainRoomId;
        this.broadcastEveryTicks = Math.max(1, broadcastEveryTicks);
        this.pingWarningMs = pingWarningMs;
        this.pingOfflineMs = pingOfflineMs;
        this.inputQueueCapacity = Math.max(16, inputQueueCapacity);
    }

    @Override
    public synchronized String getOrCreateRoom() {
        if (!roomManager.isRoomExists(mainRoomId)) {
            roomManager.createRoom(mainRoomId, "SERVER");
            GameState state = roomManager.getRoom(mainRoomId);
            if (state != null) state.setPhase("menu");
            activeDedicated.put(mainRoomId, false);
        }
        roomEngines.computeIfAbsent(mainRoomId, k -> createRoomEngine());
        inputQueues.computeIfAbsent(mainRoomId, k -> new ArrayBlockingQueue<>(inputQueueCapacity));
        roomLocks.putIfAbsent(mainRoomId, new Object());
        return mainRoomId;
    }

    private IPhysicsEngine createRoomEngine() {
        return PhysicsEngine.createDefault(new GameEventBus());
    }

    @Override
    public boolean isRoomActive(String roomId) {
        return Boolean.TRUE.equals(activeDedicated.get(roomId));
    }

    @Override
    public void join(String roomId, Player player, WebSocketSession session) {
        if (player == null || player.getId() == null) return;
        getOrCreateRoom();
        synchronized (lockFor(roomId)) {
            GameState state = roomManager.getRoom(roomId);
            boolean isLateJoin = isRoomActive(roomId) && state != null && "playing".equals(state.getPhase());
            roomManager.joinRoom(roomId, player);
            if (session != null) sessionManager.bindRoom(session.getId(), roomId);
            if (isLateJoin && state != null) {
                engineFor(roomId).initJoiningPlayer(state, player);
            }
            if (state != null && state.getPlayers().size() >= 1 && !isRoomActive(roomId)) {
                startGameInternal(roomId, state);
            }
        }
    }

    @Override
    public void startGame(String roomId) {
        GameState state = roomManager.getRoom(roomId);
        if (state == null) return;
        synchronized (lockFor(roomId)) {
            startGameInternal(roomId, state);
        }
    }

    private void startGameInternal(String roomId, GameState state) {
        engineFor(roomId).startGame(state);
        activeDedicated.put(roomId, true);
    }

    @Override
    public void handleInput(String roomId, String playerId, String action) {
        if (roomId == null || playerId == null || action == null || !VALID_INPUT_ACTIONS.contains(action)) return;
        ArrayBlockingQueue<PendingInput> queue = inputQueues.computeIfAbsent(roomId,
                k -> new ArrayBlockingQueue<>(inputQueueCapacity));
        GameState state = roomManager.getRoom(roomId);
        if (state == null || state.getPlayers().get(playerId) == null) return;
        if (!queue.offer(new PendingInput(playerId, action))) {
            queue.poll();
            if (!queue.offer(new PendingInput(playerId, action))) return;
            droppedInputs.computeIfAbsent(roomId, k -> new AtomicLong()).incrementAndGet();
        }
    }

    public long getDroppedInputCount(String roomId) {
        AtomicLong counter = droppedInputs.get(roomId);
        return counter != null ? counter.get() : 0L;
    }

    public int getQueuedInputCount(String roomId) {
        ArrayBlockingQueue<PendingInput> queue = inputQueues.get(roomId);
        return queue != null ? queue.size() : 0;
    }

    @Scheduled(fixedRateString = "${dedicated.tick-ms:8}")
    @Override
    public void tick() {
        for (String roomId : inputQueues.keySet().toArray(String[]::new)) {
            GameState state = roomManager.getRoom(roomId);
            if (state == null) continue;
            synchronized (lockFor(roomId)) {
                state = roomManager.getRoom(roomId);
                if (state == null) continue;
                drainInputs(roomId, state);

                if (!Boolean.TRUE.equals(activeDedicated.get(roomId))) continue;
                IPhysicsEngine engine = engineFor(roomId);
                engine.update(state);

                updateDisconnectTimeouts(roomId, state);
                int counter = broadcastCounters.getOrDefault(roomId, 0) + 1;
                if (counter >= broadcastEveryTicks) {
                    broadcastCounters.put(roomId, 0);
                    broadcastState(roomId, state);
                } else {
                    broadcastCounters.put(roomId, counter);
                }
                if ("gameover".equals(state.getPhase())) {
                    activeDedicated.put(roomId, false);
                }
            }
        }
    }

    private void drainInputs(String roomId, GameState state) {
        ArrayBlockingQueue<PendingInput> queue = inputQueues.get(roomId);
        if (queue == null) return;
        IPhysicsEngine engine = engineFor(roomId);
        PendingInput pending;
        int budget = inputQueueCapacity;
        while (budget-- > 0 && (pending = queue.poll()) != null) {
            Player p = state.getPlayers().get(pending.playerId());
            if (p == null || p.isDisconnected()) continue;
            String action = pending.action();
            switch (action) {
                case "start" -> {
                    if ("menu".equals(state.getPhase()) || "gameover".equals(state.getPhase())) {
                        startGameInternal(roomId, state);
                    }
                }
                case "respawn" -> {
                    if (!p.isActive()) engine.respawnPlayer(state, p);
                }
                case "pause" -> {
                    if (p.isActive()) p.setPaused(true);
                }
                case "resume" -> {
                    if (p.isActive()) p.setPaused(false);
                }
                default -> engine.handleInput(p, action);
            }
        }
    }

    private void updateDisconnectTimeouts(String roomId, GameState state) {
        long now = System.currentTimeMillis();
        for (Player p : state.getPlayers().values()) {
            if (p.isDisconnected()) continue;
            if (p.getLastPingTime() <= 0) {
                p.setLastPingTime(now);
                continue;
            }
            long elapsed = now - p.getLastPingTime();
            if (elapsed > pingWarningMs && p.isPingAcknowledged()) {
                p.setPingAcknowledged(false);
                sendPing(roomId, p.getId());
            } else if (elapsed > pingOfflineMs && !p.isPingAcknowledged()) {
                p.setDisconnected(true);
                p.setOfflineTime(now);
                p.setPaused(true);
                LOG.info("[Dedicated] Player {} marked offline", p.getName());
            }
        }
    }

    public void updateHeartbeat(String roomId, String playerId, boolean pong) {
        GameState state = roomManager.getRoom(roomId);
        if (state == null) return;
        synchronized (lockFor(roomId)) {
            Player p = state.getPlayers().get(playerId);
            if (p == null) return;
            p.setLastPingTime(System.currentTimeMillis());
            if (pong) {
                p.setPingAcknowledged(true);
            } else {
                p.setDisconnected(false);
            }
        }
    }

    private final Map<String, Integer> broadcastCounters = new ConcurrentHashMap<>();
    private final Map<String, Long> stateBroadcastSequence = new ConcurrentHashMap<>();

    private void sendPing(String roomId, String playerId) {
        Map<String, Object> ping = Map.of("type", "ping", "roomId", roomId,
                "playerId", playerId, "timestamp", System.currentTimeMillis());
        String json;
        try {
            json = objectMapper.writeValueAsString(ping);
        } catch (Exception e) {
            LOG.warn("[Dedicated] Ping serialize failed", e);
            return;
        }
        TextMessage tm = new TextMessage(json);
        for (WebSocketSession s : sessionManager.getAllSessions().values()) {
            if (roomId.equals(sessionManager.getRoomId(s.getId())) && s.isOpen()) {
                sendSafely(s, tm);
            }
        }
    }

    @Override
    public GameState getGameState() {
        return roomManager.getRoom(mainRoomId);
    }

    private IPhysicsEngine engineFor(String roomId) {
        return roomEngines.computeIfAbsent(roomId, k -> createRoomEngine());
    }

    private Object lockFor(String roomId) {
        return roomLocks.computeIfAbsent(roomId, k -> new Object());
    }

    private void broadcastState(String roomId, GameState state) {
        try {
            String payloadJson = objectMapper.writeValueAsString(state);
            Map<String, Object> envelope = new java.util.LinkedHashMap<>();
            envelope.put("type", "state");
            envelope.put("payload", payloadJson);
            envelope.put("tick", stateBroadcastSequence.compute(roomId, (k, v) -> v == null ? 1L : v + 1L));
            String json = objectMapper.writeValueAsString(envelope);
            TextMessage tm = new TextMessage(json);
            for (WebSocketSession s : sessionManager.getAllSessions().values()) {
                if (roomId.equals(sessionManager.getRoomId(s.getId())) && s.isOpen()) {
                    sendSafely(s, tm);
                }
            }
        } catch (Exception e) {
            LOG.warn("[Dedicated] Broadcast failed for room {}", roomId, e);
        }
    }

    private void sendSafely(WebSocketSession session, TextMessage message) {
        try {
            synchronized (session) {
                if (session.isOpen()) session.sendMessage(message);
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("[Dedicated] Send to {} failed: {}", session.getId(), e.getMessage());
        }
    }
}
