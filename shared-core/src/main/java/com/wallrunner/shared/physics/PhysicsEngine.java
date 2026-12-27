package com.wallrunner.shared.physics;

import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.physics.subsystem.*;
import com.wallrunner.shared.event.GameEventBus;
import com.wallrunner.shared.event.PhaseChangeEvent;
import com.wallrunner.shared.event.PlayerJumpEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.wallrunner.shared.constants.GameConstants.*;

/**
 * 物理引擎主实现 —— Facade + 组合模式。
 * 
 * UML 建模意义：
 * - 实现 IPhysicsEngine 接口（实现关系）。
 * - 组合 12 个子系统（组合关系，实心菱形）。
 * - 通过 GameEventBus 发布事件（依赖关系）。
 * 
 * 设计原则：
 * - 单一职责（SRP）：本类仅做调度，不做具体物理计算。
 * - 依赖倒置（DIP）：依赖子系统接口而非实现。
 * - 开闭原则（OCP）：新增子系统只需修改构造器，不影响调用方。
 */
public class PhysicsEngine implements IPhysicsEngine {

    private final IMovementSystem movementSystem;
    private final ICollisionDetector collisionDetector;
    private final IObstacleManager obstacleManager;
    private final ICollectibleManager collectibleManager;
    private final ICameraSystem cameraSystem;
    private final IKnockbackSystem knockbackSystem;
    private final IInvincibilitySystem invincibilitySystem;
    private final IDeathSystem deathSystem;
    private final IScoreCalculator scoreCalculator;
    private final IDifficultyManager difficultyManager;
    private final IPlayerCollisionResolver playerCollisionResolver;
    private final IInputHandler inputHandler;
    private final GameEventBus eventBus;
    private final java.util.Random random;

    // 复用缓冲区，避免每帧创建新对象
    private final Map<String, Boolean> blockedMap = new HashMap<>(16);
    private final List<Player> collidable = new ArrayList<>(8);
    private final List<Player> activePlayersBuf = new ArrayList<>(8);

    public PhysicsEngine(IMovementSystem movementSystem,
                         ICollisionDetector collisionDetector,
                         IObstacleManager obstacleManager,
                         ICollectibleManager collectibleManager,
                         ICameraSystem cameraSystem,
                         IKnockbackSystem knockbackSystem,
                         IInvincibilitySystem invincibilitySystem,
                         IDeathSystem deathSystem,
                         IScoreCalculator scoreCalculator,
                         IDifficultyManager difficultyManager,
                         IPlayerCollisionResolver playerCollisionResolver,
                         IInputHandler inputHandler,
                         GameEventBus eventBus) {
        this(movementSystem, collisionDetector, obstacleManager, collectibleManager, cameraSystem,
                knockbackSystem, invincibilitySystem, deathSystem, scoreCalculator, difficultyManager,
                playerCollisionResolver, inputHandler, eventBus, new java.util.Random());
    }

    public PhysicsEngine(IMovementSystem movementSystem,
                         ICollisionDetector collisionDetector,
                         IObstacleManager obstacleManager,
                         ICollectibleManager collectibleManager,
                         ICameraSystem cameraSystem,
                         IKnockbackSystem knockbackSystem,
                         IInvincibilitySystem invincibilitySystem,
                         IDeathSystem deathSystem,
                         IScoreCalculator scoreCalculator,
                         IDifficultyManager difficultyManager,
                         IPlayerCollisionResolver playerCollisionResolver,
                         IInputHandler inputHandler,
                         GameEventBus eventBus,
                         java.util.Random random) {
        this.movementSystem = movementSystem;
        this.collisionDetector = collisionDetector;
        this.obstacleManager = obstacleManager;
        this.collectibleManager = collectibleManager;
        this.cameraSystem = cameraSystem;
        this.knockbackSystem = knockbackSystem;
        this.invincibilitySystem = invincibilitySystem;
        this.deathSystem = deathSystem;
        this.scoreCalculator = scoreCalculator;
        this.difficultyManager = difficultyManager;
        this.playerCollisionResolver = playerCollisionResolver;
        this.inputHandler = inputHandler;
        this.eventBus = eventBus;
        this.random = java.util.Objects.requireNonNull(random);
    }

    /**
     * 工厂方法：构建默认配置的物理引擎。
     * UML 建模意义：展示创建型模式（工厂方法）。
     */
    public static PhysicsEngine createDefault(GameEventBus eventBus) {
        return createDefault(eventBus, new java.util.Random());
    }

    public static PhysicsEngine createDefault(GameEventBus eventBus, long seed) {
        return createDefault(eventBus, new java.util.Random(seed));
    }

    public static PhysicsEngine createDefault(GameEventBus eventBus, java.util.Random random) {
        ICollisionDetector collisionDetector = new CollisionSystem();
        IKnockbackSystem knockbackSystem = new KnockbackSystem();
        return new PhysicsEngine(
                new MovementSystem(collisionDetector),
                collisionDetector,
                new ObstacleManager(collisionDetector, random),
                new CollectibleManager(collisionDetector, random),
                new CameraSystem(),
                knockbackSystem,
                new InvincibilitySystem(),
                new DeathSystem(eventBus),
                new ScoreSystem(eventBus),
                new DifficultyManager(),
                new PlayerCollisionResolver(knockbackSystem, eventBus),
                new InputHandler(),
                eventBus,
                random
        );
    }

/**
     * 全新游戏初始化（menu / gameover → playing 时调用）。
     * 所有玩家状态重置：位置、分数、生命、高度基准等全部归零。
     */
    @Override
    public void initState(GameState state) {
        state.getObstacles().clear();
        state.getCollectibles().clear();
        state.setFrames(0);
        state.setPhase("menu");
        state.setDifficultyLevel(1);
        state.setDifficultyAccumulator(0.0);

        int i = 0;
        double initCameraY = 0 - CANVAS_HEIGHT * CAMERA_OFFSET_RATIO;
        for (Player p : state.getPlayers().values()) {
            resetPlayer(p, i, initCameraY);
            i++;
        }
        state.setCameraY(initCameraY);
        state.setCameraTargetY(initCameraY);
        state.setNextSpawnCameraY(initCameraY - random(40, 80));
        state.setTimeBonusAccumulator(0.0);
        if (state.getTimeBonusInterval() <= 0) state.setTimeBonusInterval(5.0);
        if (state.getTimeBonusPoints() <= 0) state.setTimeBonusPoints(10);
        state.setNextCollectibleSpawnY(initCameraY - 200);
    }

/**
     * 全新局初始化：重置玩家所有状态，Y = 0, joinOffsetY = 0，高度从0开始累计。
     */
    private void resetPlayer(Player p, int index, double initCameraY) {
        p.setActive(true);
        p.setSide((index % 2 == 0) ? "left" : "right");
        p.setX("left".equals(p.getSide()) ? WALL_WIDTH : CANVAS_WIDTH - WALL_WIDTH - PLAYER_SIZE);
        p.setY(0);
        p.setJumping(false);
        p.setVy(0);
        p.setScore(0);
        p.setBaseScore(0);
        p.setLives(MAX_LIVES);
        p.setPaused(false);
        p.setBlocked(false);
        p.setCameraY(initCameraY);
        p.setCameraTargetY(initCameraY);
        p.setJoinOffsetY(0);
        p.setTimeBonusScore(0);
        p.setSpectator(false);
        p.setKnockedBack(false);
        p.setInvincible(false);
        p.setRotationAngle(0);
        p.setReturningToWall(false);
        p.setCoinsCollected(0);
        p.setComboCount(0);
        p.setActivePowerUp("");
        p.setPowerUpTimer(0);
        p.setEffects(new java.util.ArrayList<>());
        p.setCollectibleType("");
        p.setCollectibleCount(0);
    }

    @Override
    public void update(GameState state) {
        if (!"playing".equals(state.getPhase())) return;
        state.setFrames(state.getFrames() + 1);

        List<Player> activePlayers = getActivePlayers(state);
        if (activePlayers.isEmpty()) {
            deathSystem.checkAllDead(state);
            return;
        }

        // 1. 障碍物移动与回收
        obstacleManager.updateObstacles(state, activePlayers);

        // 2. 击退、无敌状态处理
        for (Player p : activePlayers) {
            knockbackSystem.processKnockback(p);
            invincibilitySystem.processInvincibility(p);
        }

        // 3. 玩家移动与碰撞
        blockedMap.clear();
        collidable.clear();
        for (Player player : activePlayers) {
            if (!player.isPaused()) {
                boolean blocked = movementSystem.updatePlayerMovement(player, state.getObstacles(), activePlayers);
                blockedMap.put(player.getId(), blocked);
                collidable.add(player);
            } else {
                blockedMap.put(player.getId(), false);
            }
        }

        // 4. 玩家间碰撞
        int size = collidable.size();
        for (int i = 0; i < size; i++) {
            Player a = collidable.get(i);
            if (a.isPaused()) continue;
            for (int j = i + 1; j < size; j++) {
                Player b = collidable.get(j);
                if (b.isPaused()) continue;
                if (playerCollisionResolver.checkPlayerCollision(a, b)) {
                    playerCollisionResolver.resolvePlayerCollision(a, b);
                }
            }
        }

        // 5. 每个玩家独立摄像机
        cameraSystem.updatePlayerCameras(activePlayers, blockedMap);

        // 6. 显示摄像机
        cameraSystem.updateDisplayCamera(state, activePlayers);

        // 7. 同步 blocked 标记
        for (Player p : activePlayers) {
            p.setBlocked(blockedMap.getOrDefault(p.getId(), false));
        }

        // 8. 死亡判断
        deathSystem.checkDeathLine(state);

        // 9. 检查全灭
        deathSystem.checkAllDead(state);

        // 10. 时间奖励
        scoreCalculator.applyTimeBonus(state, activePlayers);

        // 11. 重新计分
        scoreCalculator.recalculateScores(activePlayers);

        // 12. 生成障碍物
        obstacleManager.checkSpawn(state);

        // 13. 难度递增
        difficultyManager.updateDifficulty(state, activePlayers);

        // 14. 可收集物系统
        collectibleManager.updateCollectibles(state, activePlayers);
    }

    @Override
    public void handleInput(Player player, String inputType) {
        inputHandler.handleInput(player, inputType);
        if ("jump".equals(inputType)) {
            eventBus.publish(new PlayerJumpEvent(player.getId(), player.getX(), player.getY(), player.getSide()));
        }
    }

    @Override
    public void startGame(GameState state) {
        if ("menu".equals(state.getPhase()) || "gameover".equals(state.getPhase())) {
            String oldPhase = state.getPhase();
            initState(state);
            state.setPhase("playing");
            eventBus.publish(new PhaseChangeEvent("system", oldPhase, "playing"));
        }
    }

/**
     * 新玩家加入房间时的初始化（多人模式中途加入）。
     *
     * 机制要点：
     * - 与"完全死亡后重生"（GameController.onRestart）逻辑类似。
     * - 从最末端活跃玩家处开始（Y = last.getY()），joinOffsetY 同步设置。
     * - 新玩家高度从0开始累计，不继承之前任何玩家的进度。
     */
    @Override
    public void initJoiningPlayer(GameState state, Player player) {
        List<Player> activePlayers = getActivePlayers(state);
        if (activePlayers.isEmpty()) return;
        Player last = activePlayers.stream()
                .max(Comparator.comparingDouble(Player::getY))
                .orElse(null);
        if (last == null) return;

        double joinY = last.getY();
        player.setActive(true);
        player.setSide("left".equals(last.getSide()) ? "right" : "left");
        player.setX("left".equals(player.getSide()) ? WALL_WIDTH : CANVAS_WIDTH - WALL_WIDTH - PLAYER_SIZE);
        player.setY(joinY);
        player.setJoinOffsetY(joinY);
        player.setTimeBonusScore(0);
        player.setJumping(false);
        player.setVy(0);
        player.setLives(MAX_LIVES);
        player.setPaused(false);
        player.setBlocked(false);
        player.setCameraY(last.getCameraY());
        player.setCameraTargetY(last.getCameraTargetY());
        player.setSpectator(false);
        player.setCoinsCollected(0);
        player.setComboCount(0);
        player.setCollectibleType("");
        player.setCollectibleCount(0);
    }

    /**
     * 完全死亡后重生（lives <= 0 → spectator 后手动触发）。
     *
     * 机制要点（与 initJoiningPlayer 区分）：
     * - 重置分数：score = 0, baseScore = 0，高度重新累计。
     * - 重生位置 = 最末端活跃玩家的 Y + 300（该玩家高度数值 -30）。
     * - joinOffsetY 同步重置到重生位置，确保高度从该点重新开始计算。
     */
    @Override
    public void respawnPlayer(GameState state, Player player) {
        double fallbackY = 0;
        for (Player p : state.getPlayers().values()) {
            if (p.isActive() && p.getY() > fallbackY) {
                fallbackY = p.getY();
            }
        }
        double spawnY = fallbackY + 300;
        player.setActive(true);
        player.setLives(MAX_LIVES);
        player.setScore(0);
        player.setBaseScore(0);
        player.setTimeBonusScore(0);
        player.setCoinsCollected(0);
        player.setJoinOffsetY(spawnY);
        player.setY(spawnY);
        player.setSide("left".equals(player.getSide()) ? "right" : "left");
        player.setX("left".equals(player.getSide()) ? WALL_WIDTH + 5 : CANVAS_WIDTH - WALL_WIDTH - PLAYER_SIZE - 5);
        player.setVy(0);
        player.setBlocked(false);
        player.setPaused(false);
        player.setInvincible(true);
        player.setInvincibleTimer(2.0);
        player.setSpectator(false);
        player.setKnockedBack(false);
        player.setJumping(false);
        player.setRotationAngle(0);
        player.setTargetRotation(0);
        double spawnCamY = spawnY - CANVAS_HEIGHT * CAMERA_OFFSET_RATIO;
        player.setCameraY(spawnCamY);
        player.setCameraTargetY(spawnCamY);
    }

    private List<Player> getActivePlayers(GameState state) {
        activePlayersBuf.clear();
        for (Player p : state.getPlayers().values()) {
            if (p.isActive()) activePlayersBuf.add(p);
        }
        return activePlayersBuf;
    }

    private int random(int min, int max) {
        return random.nextInt(max - min + 1) + min;
    }
}
