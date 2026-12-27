package com.wallrunner.shared.session;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.GameStateCopier;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.event.GameEventBus;
import com.wallrunner.shared.physics.IPhysicsEngine;
import com.wallrunner.shared.physics.PhysicsEngine;
import com.wallrunner.shared.snapshot.GameSnapshot;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.function.Consumer;

/**
 * 会话级模拟内核：独立持有可变 GameState、PhysicsEngine、GameEventBus 与随机源。
 *
 * 生命周期与线程约束：
 * - start() 前不接受 tick 更新；close() 后忽略后续输入、任务与 tick，并关闭事件总线。
 * - 第一个调用 tick 的线程成为唯一模拟写线程；之后其他线程调用 tick 会抛出 IllegalStateException。
 * - submitInput / submitTask 可由任意线程调用，只写入有界队列，由写线程在 tick 中消费。
 * - 输入队列满时丢弃最旧未处理输入；控制任务队列满时拒绝新任务（不阻塞调用线程）。
 * - deltaTime 单位为秒，内部按 fixedStepSeconds 固定步长推进，单帧补偿最多 maxCatchUpTicks 次。
 */
public class GameSimulation {
    public static final int DEFAULT_INPUT_CAPACITY = 256;
    public static final int DEFAULT_TASK_CAPACITY = 512;
    public static final int DEFAULT_MAX_CATCH_UP_TICKS = 5;
    public static final double CLIENT_FIXED_STEP_SECONDS = 1.0 / 120.0;

    private final GameState state;
    private final IPhysicsEngine physics;
    private final GameEventBus eventBus;
    private final double fixedStepSeconds;
    private final int maxCatchUpTicks;
    private final ArrayBlockingQueue<GameCommand> commandQueue;
    private final int commandCapacity;
    private final ArrayBlockingQueue<Consumer<GameState>> taskQueue;
    private final Map<String, Long> lastInputSequence = new LinkedHashMap<>();

    private volatile boolean started;
    private volatile boolean paused;
    private volatile boolean closed;
    private volatile long writerThreadId = -1;
    private volatile long tickSequence;
    private volatile GameSnapshot publishedSnapshot;
    private volatile Map<String, Long> inputAcks = Map.of();
    private double accumulator;
    private long droppedInputCount;

    public GameSimulation(GameState initialState, IPhysicsEngine physics, GameEventBus eventBus,
                          double fixedStepSeconds, int maxCatchUpTicks, int commandQueueCapacity,
                          boolean initWorld) {
        this(initialState, physics, eventBus, fixedStepSeconds, maxCatchUpTicks, commandQueueCapacity, initWorld, true);
    }

    public GameSimulation(GameState initialState, IPhysicsEngine physics, GameEventBus eventBus,
                          double fixedStepSeconds, int maxCatchUpTicks, int commandQueueCapacity,
                          boolean initWorld, boolean copyInitialState) {
        if (!copyInitialState) {
            this.state = initialState != null ? initialState : new GameState();
        } else {
            this.state = GameStateCopier.deepCopy(initialState != null ? initialState : new GameState());
        }
        this.physics = physics;
        this.eventBus = eventBus;
        this.fixedStepSeconds = fixedStepSeconds;
        this.maxCatchUpTicks = Math.max(1, maxCatchUpTicks);
        this.commandCapacity = Math.max(1, commandQueueCapacity);
        this.commandQueue = new ArrayBlockingQueue<>(this.commandCapacity);
        this.taskQueue = new ArrayBlockingQueue<>(DEFAULT_TASK_CAPACITY);
        if (initWorld) physics.initState(this.state);
        this.publishedSnapshot = GameSnapshot.from(this.state, 0L);
    }

    public static GameSimulation createSeeded(GameState initialState, long seed,
                                             double fixedStepSeconds, boolean initWorld) {
        GameEventBus bus = new GameEventBus();
        PhysicsEngine engine = PhysicsEngine.createDefault(bus, seed);
        return new GameSimulation(initialState, engine, bus, fixedStepSeconds,
                DEFAULT_MAX_CATCH_UP_TICKS, DEFAULT_INPUT_CAPACITY, initWorld);
    }

    public void start() {
        if (closed) return;
        started = true;
        paused = false;
    }

    public void pause() {
        if (!closed) paused = true;
    }

    public void resume() {
        if (!closed) {
            started = true;
            paused = false;
        }
    }

    public boolean isPaused() { return paused; }
    public boolean isClosed() { return closed; }
    public boolean isStarted() { return started; }

    public boolean trySubmitInput(GameCommand command) {
        if (closed || command == null) return false;
        if (commandQueue.offer(command)) return true;
        commandQueue.poll();
        boolean offered = commandQueue.offer(command);
        if (offered) droppedInputCount++;
        return offered;
    }

    public boolean submitTask(Consumer<GameState> task) {
        if (closed || task == null) return false;
        return taskQueue.offer(task);
    }

    public void tick(double deltaTimeSeconds) {
        if (closed || !started) return;
        if (Double.isNaN(deltaTimeSeconds) || deltaTimeSeconds < 0) {
            throw new IllegalArgumentException("deltaTimeSeconds must be finite and >= 0");
        }
        long currentThread = Thread.currentThread().threadId();
        if (writerThreadId < 0) {
            writerThreadId = currentThread;
        } else if (writerThreadId != currentThread) {
            throw new IllegalStateException("Simulation tick must run on writer thread " + writerThreadId
                    + " but was called on " + currentThread);
        }

        Consumer<GameState> task;
        int taskBudget = DEFAULT_TASK_CAPACITY;
        while (taskBudget-- > 0 && (task = taskQueue.poll()) != null) {
            task.accept(state);
        }

        GameCommand command;
        int commandBudget = commandCapacity;
        while (commandBudget-- > 0 && (command = commandQueue.poll()) != null) {
            if (command.sequence() > 0) {
                Long last = lastInputSequence.get(command.playerId());
                if (last != null && command.sequence() <= last) continue;
            }
            applyCommand(state, command);
            if (command.sequence() > 0) lastInputSequence.put(command.playerId(), command.sequence());
        }
        while (lastInputSequence.size() > 256) {
            var it = lastInputSequence.entrySet().iterator();
            if (it.hasNext()) { it.next(); it.remove(); }
        }
        inputAcks = Collections.unmodifiableMap(new LinkedHashMap<>(lastInputSequence));

        if (!paused) {
            accumulator = Math.min(accumulator + deltaTimeSeconds, fixedStepSeconds * maxCatchUpTicks);
            int steps = 0;
            while (accumulator + 1e-12 >= fixedStepSeconds && steps < maxCatchUpTicks) {
                physics.update(state);
                accumulator -= fixedStepSeconds;
                steps++;
            }
        }
        tickSequence++;
        publishedSnapshot = GameSnapshot.from(state, tickSequence);
    }

    protected void applyCommand(GameState world, GameCommand command) {
        Player player = world.getPlayers().get(command.playerId());
        switch (command.action()) {
            case "start" -> physics.startGame(world);
            case "jump" -> {
                if (player != null) physics.handleInput(player, "jump");
            }
            case "respawn" -> {
                if (player != null && !player.isActive()) physics.respawnPlayer(world, player);
            }
            case "pause" -> {
                if (player != null) player.setPaused(true);
            }
            case "resume" -> {
                if (player != null) player.setPaused(false);
            }
            default -> { /* 未知本地动作忽略，不抛到模拟循环 */ }
        }
    }

    public GameSnapshot getSnapshot() {
        return publishedSnapshot;
    }

    public Map<String, Long> getInputAcks() {
        return inputAcks;
    }

    public IPhysicsEngine getPhysicsEngine() {
        return physics;
    }

    public GameEventBus getEventBus() {
        return eventBus;
    }

    public long getTickSequence() {
        return tickSequence;
    }

    public long getDroppedInputCount() {
        return droppedInputCount;
    }

    public int getPendingCommandCount() {
        return commandQueue.size() + taskQueue.size();
    }

    public void close() {
        if (closed) return;
        closed = true;
        commandQueue.clear();
        taskQueue.clear();
        eventBus.close();
        tickSequence++;
        publishedSnapshot = GameSnapshot.from(state, tickSequence);
    }
}
