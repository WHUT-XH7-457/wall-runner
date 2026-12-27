package com.wallrunner.server.service;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.GameStateCopier;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.event.GameEventBus;
import com.wallrunner.shared.physics.IPhysicsEngine;
import com.wallrunner.shared.physics.PhysicsEngine;
import com.wallrunner.shared.session.GameSimulation;
import com.wallrunner.shared.snapshot.GameSnapshot;
import com.wallrunner.shared.snapshot.PlayerSnapshot;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单个 Dedicated 权威房间。网络线程只调用 submitTask / trySubmitInput 入队；
 * 所有 GameState/Player 写入都只发生在 GameSimulation 的模拟写线程中。
 */
public class DedicatedRoom implements AutoCloseable {
    public interface Broadcaster {
        void broadcast(String roomId, GameSnapshot snapshot, Map<String, Long> inputAcks);
    }

    public interface PingSender {
        void sendPing(String roomId, String playerId);
    }

    /** 离线实体保留窗口与重连 token TTL 一致；排行榜在 60s 后隐藏的规则不变。 */
    public static final long OFFLINE_ENTITY_RETENTION_MS = 120_000L;

    private final String roomId;
    private final GameState sharedState;
    private final GameSimulation simulation;
    private final IPhysicsEngine physics;
    private final Set<String> memberIds = ConcurrentHashMap.newKeySet();
    private final int broadcastEveryTicks;
    private final long pingWarningMs;
    private final long pingOfflineMs;
    private final double fixedStepSeconds;
    private final Broadcaster broadcaster;
    private final PingSender pingSender;

    private long metadataVersion;
    private long lastMetadataSent;
    private int broadcastCounter;
    private boolean gameOverSent;
    private volatile boolean closed;

    public DedicatedRoom(String roomId, GameState sharedState, long seed, long tickMs,
                         int broadcastEveryTicks, long pingWarningMs, long pingOfflineMs,
                         int inputQueueCapacity, Broadcaster broadcaster, PingSender pingSender) {
        this.roomId = roomId;
        this.sharedState = sharedState;
        this.sharedState.setPhase("menu");
        GameEventBus bus = new GameEventBus();
        PhysicsEngine engine = PhysicsEngine.createDefault(bus, seed);
        this.physics = engine;
        this.fixedStepSeconds = Math.max(0.001, tickMs / 1000.0);
        this.broadcastEveryTicks = Math.max(1, broadcastEveryTicks);
        this.pingWarningMs = pingWarningMs;
        this.pingOfflineMs = pingOfflineMs;
        this.broadcaster = broadcaster;
        this.pingSender = pingSender;
        // sharedState 所有权自此交给 simulation 写线程，除读取外不再从其他线程修改。
        this.simulation = new GameSimulation(sharedState, engine, bus, fixedStepSeconds,
                GameSimulation.DEFAULT_MAX_CATCH_UP_TICKS, inputQueueCapacity, true, false);
        this.simulation.start();
    }

    public String getRoomId() { return roomId; }
    public GameState registryState() { return sharedState; }

    public boolean isActive() {
        return "playing".equals(simulation.getSnapshot().phase());
    }

    public boolean isMember(String playerId) {
        return memberIds.contains(playerId);
    }

    public boolean isPlayerDisconnected(String playerId) {
        PlayerSnapshot p = simulation.getSnapshot().players().get(playerId);
        return p != null && p.disconnected();
    }

    public int memberCount() { return memberIds.size(); }

    public void join(Player player) {
        if (closed || player == null || player.getId() == null) return;
        Player incoming = GameStateCopier.copyPlayer(player);
        memberIds.add(incoming.getId());
        metadataVersion++;
        long now = System.currentTimeMillis();
        simulation.submitTask(world -> {
            Player existing = world.getPlayers().get(incoming.getId());
            if (existing == null) {
                Player placed = GameStateCopier.copyPlayer(incoming);
                if ("playing".equals(world.getPhase())) physics.initJoiningPlayer(world, placed);
                placed.setLastPingTime(now);
                world.getPlayers().put(placed.getId(), placed);
            } else {
                boolean wasDisconnected = existing.isDisconnected();
                existing.setDisconnected(false);
                existing.setOfflineTime(0L);
                existing.setLastPingTime(now);
                existing.setPingAcknowledged(true);
                existing.setPaused(false);
                existing.setName(incoming.getName());

                if (wasDisconnected && existing.isActive()) {
                    double fallbackY = 0;
                    for (Player other : world.getPlayers().values()) {
                        if (other.isActive() && other != existing && other.getY() > fallbackY) fallbackY = other.getY();
                    }
                    double spawnY = fallbackY + 300;
                    if (existing.getOfflinePreservedScore() > 0) {
                        existing.setBaseScore(existing.getOfflinePreservedScore());
                        existing.setOfflinePreservedScore(0);
                    }
                    existing.setTimeBonusScore(0);
                    existing.setCoinsCollected(0);
                    existing.setY(spawnY);
                    existing.setJoinOffsetY(spawnY);
                    double camY = spawnY - com.wallrunner.shared.constants.GameConstants.CANVAS_HEIGHT
                            * com.wallrunner.shared.constants.GameConstants.CAMERA_OFFSET_RATIO;
                    existing.setCameraY(camY);
                    existing.setCameraTargetY(camY);
                }
            }
            if (!"playing".equals(world.getPhase())) physics.startGame(world);
        });
    }

    public void startGame() {
        if (closed) return;
        simulation.submitTask(world -> physics.startGame(world));
    }

    public void submitInput(String playerId, String action, long sequence) {
        if (closed || !memberIds.contains(playerId)) return;
        simulation.trySubmitInput(new GameCommand(playerId, action, Math.max(0L, sequence), System.currentTimeMillis()));
    }

    public void leave(String playerId) {
        if (playerId == null) return;
        memberIds.remove(playerId);
        metadataVersion++;
        if (closed) return;
        long now = System.currentTimeMillis();
        simulation.submitTask(world -> {
            Player p = world.getPlayers().get(playerId);
            if (p != null && !p.isDisconnected()) {
                p.setDisconnected(true);
                p.setOfflineTime(now);
                p.setPaused(true);
                p.setOfflinePreservedScore(p.getScore());
            }
        });
    }

    public void updateHeartbeat(String playerId, boolean pong) {
        if (closed || !memberIds.contains(playerId)) return;
        long now = System.currentTimeMillis();
        simulation.submitTask(world -> {
            Player p = world.getPlayers().get(playerId);
            if (p == null) return;
            p.setLastPingTime(now);
            if (pong) p.setPingAcknowledged(true);
            else p.setDisconnected(false);
        });
    }

    /** 仅由模拟写线程调用。 */
    public void tick(long nowMillis) {
        if (closed) return;
        simulation.submitTask(world -> checkTimeouts(world, nowMillis));
        simulation.tick(fixedStepSeconds);

        GameSnapshot snap = simulation.getSnapshot();
        Map<String, Long> acks = simulation.getInputAcks();
        boolean phasePlaying = "playing".equals(snap.phase());
        boolean metadataDirty = metadataVersion != lastMetadataSent;
        if (phasePlaying || metadataDirty) {
            broadcastCounter++;
            if (broadcastCounter >= broadcastEveryTicks || metadataDirty) {
                broadcaster.broadcast(roomId, snap, acks);
                broadcastCounter = 0;
                lastMetadataSent = metadataVersion;
            }
            if (phasePlaying) gameOverSent = false;
        } else if ("gameover".equals(snap.phase()) && !gameOverSent) {
            broadcaster.broadcast(roomId, snap, acks);
            gameOverSent = true;
            broadcastCounter = 0;
        }
    }

    private void checkTimeouts(GameState world, long now) {
        if (!"playing".equals(world.getPhase())) return;
        for (Player p : world.getPlayers().values()) {
            if (p.isDisconnected()) continue;
            if (p.getLastPingTime() <= 0) {
                p.setLastPingTime(now);
                continue;
            }
            long elapsed = now - p.getLastPingTime();
            if (elapsed > pingWarningMs && p.isPingAcknowledged()) {
                p.setPingAcknowledged(false);
                pingSender.sendPing(roomId, p.getId());
            } else if (elapsed > pingOfflineMs && !p.isPingAcknowledged()) {
                p.setDisconnected(true);
                p.setOfflineTime(now);
                p.setPaused(true);
            }
        }
        // 过期离线实体回收，防止公共房间长期运行积累无限离线玩家
        world.getPlayers().entrySet().removeIf(e -> {
            Player p = e.getValue();
            boolean expired = p.isDisconnected() && p.getOfflineTime() > 0
                    && now - p.getOfflineTime() > OFFLINE_ENTITY_RETENTION_MS;
            if (expired) memberIds.remove(e.getKey());
            return expired;
        });
    }

    public GameSnapshot getSnapshot() { return simulation.getSnapshot(); }
    public GameSimulation getSimulation() { return simulation; }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        memberIds.clear();
        simulation.close();
    }
}
