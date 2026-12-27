package com.wallrunner.client.session;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.snapshot.GameSnapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

/** 四种客户端会话的公共队列、生命周期、关闭与快照发布骨架。 */
abstract class AbstractClientGameSession implements ClientGameSession {
    protected static final int INPUT_QUEUE_CAPACITY = 256;

    protected final SessionMode mode;
    protected final SessionNetworkBridge bridge;
    protected volatile String localPlayerId;
    protected volatile SessionStatus status = SessionStatus.CREATED;
    protected volatile GameSnapshot snapshot;

    private final ArrayBlockingQueue<GameCommand> localInputs = new ArrayBlockingQueue<>(INPUT_QUEUE_CAPACITY);
    private final AtomicLong sequenceGenerator = new AtomicLong(1L);
    private volatile String requestedPlayerId;
    private volatile boolean closeNotified;
    private long writerThreadId = -1;

    protected AbstractClientGameSession(SessionMode mode, String localPlayerId, Player template,
                                        SessionNetworkBridge bridge) {
        this.mode = mode;
        this.localPlayerId = localPlayerId != null && !localPlayerId.isBlank() ? localPlayerId : "local";
        this.bridge = bridge != null ? bridge : SessionNetworkBridge.noop();
        Player local = copyTemplate(template, this.localPlayerId);
        GameState initial = new GameState();
        initial.getPlayers().put(local.getId(), local);
        initial.setPhase("menu");
        this.snapshot = GameSnapshot.from(initial, 0L);
    }

    @Override public final SessionMode getMode() { return mode; }
    @Override public String getLocalPlayerId() { return localPlayerId; }
    @Override public SessionStatus getStatus() { return status; }
    @Override public GameSnapshot getSnapshot() { return snapshot; }

    @Override
    public void start() {
        if (status != SessionStatus.CREATED) return;
        status = SessionStatus.RUNNING;
        onStart();
    }

    protected void onStart() {}

    @Override
    public void submitInput(GameCommand command) {
        if (status != SessionStatus.RUNNING && status != SessionStatus.PAUSED) return;
        if (command == null) return;
        long seq = command.sequence() > 0 ? command.sequence() : sequenceGenerator.getAndIncrement();
        sequenceGenerator.accumulateAndGet(seq, Math::max);
        GameCommand bound = new GameCommand(localPlayerId, command.action(), seq, command.timestamp());
        if (!localInputs.offer(bound)) {
            localInputs.poll();
            localInputs.offer(bound);
        }
    }

    @Override
    public void confirmPlayerId(String playerId) {
        if (playerId != null && !playerId.isBlank()) requestedPlayerId = playerId;
    }

    @Override
    public final void tick(double deltaTime) {
        if (status == SessionStatus.CLOSED || status == SessionStatus.CREATED) return;
        if (Double.isNaN(deltaTime) || Double.isInfinite(deltaTime) || deltaTime < 0) {
            throw new IllegalArgumentException("deltaTime must be finite seconds >= 0");
        }
        long tid = Thread.currentThread().threadId();
        if (writerThreadId < 0) writerThreadId = tid;
        else if (writerThreadId != tid) {
            throw new IllegalStateException("GameSession.tick must run on its simulation/owner thread");
        }

        String nextId = requestedPlayerId;
        if (nextId != null && !nextId.equals(localPlayerId)) {
            String oldId = localPlayerId;
            localPlayerId = nextId;
            onLocalPlayerIdChanged(oldId, nextId);
        }

        drainNetworkOnTick();
        List<GameCommand> batch = new ArrayList<>();
        localInputs.drainTo(batch, INPUT_QUEUE_CAPACITY);
        for (GameCommand command : batch) {
            if (status == SessionStatus.CLOSED) break;
            handleLocalInput(command);
        }
        if (status != SessionStatus.CLOSED) {
            advanceWorldOnTick(deltaTime);
            snapshot = composeSnapshot();
        }
    }

    protected void drainNetworkOnTick() {}
    protected abstract void handleLocalInput(GameCommand command);
    protected void advanceWorldOnTick(double deltaTime) {}
    protected abstract GameSnapshot composeSnapshot();
    protected void onLocalPlayerIdChanged(String oldId, String newId) {}
    protected void onClose() {}

    @Override
    public final void close() {
        if (status == SessionStatus.CLOSED) return;
        status = SessionStatus.CLOSED;
        localInputs.clear();
        if (!closeNotified) {
            closeNotified = true;
            onClose();
        }
    }

    protected static Player copyTemplate(Player template, String id) {
        Player p = template != null ? template : new Player(id, "玩家");
        Player copy = com.wallrunner.shared.entity.GameStateCopier.copyPlayer(p);
        copy.setId(id);
        if (copy.getName() == null || copy.getName().isBlank()) copy.setName("玩家");
        return copy;
    }
}
