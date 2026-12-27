package com.wallrunner.client.session;

import com.wallrunner.client.engine.ClientPrediction;
import com.wallrunner.client.engine.InputHistory;
import com.wallrunner.client.engine.Predictor;
import com.wallrunner.client.service.SnapshotInterpolator;
import com.wallrunner.client.service.StateReconciler;
import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.GameStateCopier;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.event.GameEventBus;
import com.wallrunner.shared.physics.PhysicsEngine;
import com.wallrunner.shared.snapshot.GameSnapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** 非权威客户端会话基类：只恢复权威快照、插值远端玩家并预测本地输入，绝不推进权威世界。 */
abstract class RemoteAuthoritativeSession extends AbstractClientGameSession {
    private static final int SNAPSHOT_QUEUE_CAPACITY = 32;

    private record Envelope(GameState state, long tick, Map<String, Long> inputAcks, long receivedAtNanos) {}

    private final ArrayBlockingQueue<Envelope> snapshots = new ArrayBlockingQueue<>(SNAPSHOT_QUEUE_CAPACITY);
    private final SnapshotInterpolator interpolator = new SnapshotInterpolator();
    private final InputHistory inputHistory = new InputHistory();
    private final StateReconciler reconciler = new StateReconciler();
    private final ClientPrediction prediction;
    private final GameEventBus predictionEventBus;
    private final BooleanSupplier predictionSetting;
    private final LongSupplier clockNanos;

    private GameState workingState;
    private long lastAppliedAuthoritativeTick = Long.MIN_VALUE;
    private volatile boolean resetRequested;

    protected RemoteAuthoritativeSession(SessionMode mode, String localPlayerId, Player template,
                                         SessionNetworkBridge bridge, long seed,
                                         BooleanSupplier predictionSetting, LongSupplier clockNanos) {
        super(mode, localPlayerId, template, bridge);
        this.predictionSetting = predictionSetting;
        this.clockNanos = clockNanos;
        this.predictionEventBus = new GameEventBus();
        PhysicsEngine replayPhysics = PhysicsEngine.createDefault(predictionEventBus, seed);
        this.prediction = new ClientPrediction(new Predictor(replayPhysics));
        this.workingState = this.snapshot.toGameState();
    }

    @Override public boolean isAuthoritative() { return false; }
    @Override public boolean isPredictionEnabled() { return predictionSetting.getAsBoolean(); }

    @Override
    public void offerAuthoritativeState(GameState state, long tick, Map<String, Long> inputAcks) {
        if (state == null || status == SessionStatus.CLOSED) return;
        GameState detached = GameStateCopier.deepCopy(state);
        Map<String, Long> acks = inputAcks != null ? Map.copyOf(inputAcks) : Map.of();
        Envelope envelope = new Envelope(detached, tick, acks, clockNanos.getAsLong());
        if (!snapshots.offer(envelope)) {
            snapshots.poll();
            snapshots.offer(envelope);
        }
    }

    @Override
    public void resetAuthoritativeHistory() {
        snapshots.clear(); // 在请求当下清掉旧快照；之后到达的新快照保留
        resetRequested = true;
    }

    @Override
    protected void drainNetworkOnTick() {
        if (resetRequested) {
            resetRequested = false;
            interpolator.clear();
            inputHistory.clear();
            lastAppliedAuthoritativeTick = Long.MIN_VALUE;
        }
        List<Envelope> batch = new ArrayList<>();
        snapshots.drainTo(batch, SNAPSHOT_QUEUE_CAPACITY);
        Envelope newest = null;
        for (Envelope e : batch) {
            if (e.tick() <= lastAppliedAuthoritativeTick) continue;
            interpolator.offer(GameSnapshot.from(e.state(), e.tick()), e.receivedAtNanos());
            if (newest == null || e.tick() > newest.tick()) newest = e;
        }
        if (newest == null) return;
        long ack = newest.inputAcks().getOrDefault(localPlayerId, -1L);
        workingState = reconciler.reconcile(workingState, newest.state(), localPlayerId, inputHistory,
                isPredictionEnabled(), ack, prediction);
        lastAppliedAuthoritativeTick = newest.tick();
    }

    @Override
    protected void handleLocalInput(GameCommand command) {
        GameCommand outbound = new GameCommand(localPlayerId, command.action(), command.sequence(), command.timestamp());
        bridge.sendInput(outbound);
        if ("jump".equals(command.action()) && isPredictionEnabled()) {
            inputHistory.record(command);
            prediction.applyInput(workingState, localPlayerId, "jump");
        } else if ("pause".equals(command.action()) || "resume".equals(command.action())) {
            prediction.applyInput(workingState, localPlayerId, command.action());
        }
    }

    @Override
    protected GameSnapshot composeSnapshot() {
        long snapshotTick = lastAppliedAuthoritativeTick != Long.MIN_VALUE ? lastAppliedAuthoritativeTick : 0L;
        GameSnapshot base = GameSnapshot.from(workingState, snapshotTick);
        return interpolator.interpolateRemote(base, localPlayerId, clockNanos.getAsLong());
    }

    @Override
    protected void onLocalPlayerIdChanged(String oldId, String newId) {
        Player p = workingState.getPlayers().remove(oldId);
        if (p != null) {
            p.setId(newId);
            workingState.getPlayers().put(newId, p);
        }
        inputHistory.clear();
    }

    @Override
    protected void onClose() {
        snapshots.clear();
        interpolator.clear();
        inputHistory.clear();
        workingState.getPlayers().clear();
        predictionEventBus.close();
    }

    public int getPendingInputHistorySize() { return inputHistory.size(); }
    public int getInterpolatorHistorySize() { return interpolator.size(); }
}
