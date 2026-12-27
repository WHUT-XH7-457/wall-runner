package com.wallrunner.shared.snapshot;

import com.wallrunner.shared.entity.Collectible;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Obstacle;
import com.wallrunner.shared.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 深度不可变游戏快照，作为模拟线程与渲染/网络边界之间的唯一数据载体。
 * 集合与元素均不可变，后续模拟推进不会修改已发布快照。
 */
public record GameSnapshot(
        long tick,
        Map<String, PlayerSnapshot> players,
        List<ObstacleSnapshot> obstacles,
        String phase,
        int frames,
        double cameraY,
        double cameraTargetY,
        double nextSpawnCameraY,
        double timeBonusInterval,
        int timeBonusPoints,
        double timeBonusAccumulator,
        List<CollectibleSnapshot> collectibles,
        List<String> activeEffects,
        int difficultyLevel,
        double difficultyAccumulator,
        double nextCollectibleSpawnY) {

    public GameSnapshot {
        players = Collections.unmodifiableMap(new LinkedHashMap<>(players != null ? players : Map.of()));
        obstacles = List.copyOf(obstacles != null ? obstacles : List.of());
        phase = phase != null ? phase : "menu";
        collectibles = List.copyOf(collectibles != null ? collectibles : List.of());
        activeEffects = List.copyOf(activeEffects != null ? activeEffects : List.of());
    }

    public static GameSnapshot from(GameState state, long tick) {
        Map<String, PlayerSnapshot> players = new LinkedHashMap<>();
        if (state.getPlayers() != null) {
            state.getPlayers().entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(e -> players.put(e.getKey(), PlayerSnapshot.from(e.getValue())));
        }
        List<ObstacleSnapshot> obstacles = new ArrayList<>();
        if (state.getObstacles() != null) {
            for (Obstacle o : state.getObstacles()) obstacles.add(ObstacleSnapshot.from(o));
        }
        List<CollectibleSnapshot> collectibles = new ArrayList<>();
        if (state.getCollectibles() != null) {
            for (Collectible c : state.getCollectibles()) collectibles.add(CollectibleSnapshot.from(c));
        }
        return new GameSnapshot(
                tick, players, obstacles, state.getPhase(), state.getFrames(),
                state.getCameraY(), state.getCameraTargetY(), state.getNextSpawnCameraY(),
                state.getTimeBonusInterval(), state.getTimeBonusPoints(), state.getTimeBonusAccumulator(),
                collectibles, List.copyOf(state.getActiveEffects() != null ? state.getActiveEffects() : List.of()),
                state.getDifficultyLevel(), state.getDifficultyAccumulator(), state.getNextCollectibleSpawnY());
    }

    public GameSnapshot withPlayers(Map<String, PlayerSnapshot> newPlayers) {
        return new GameSnapshot(tick, newPlayers, obstacles, phase, frames, cameraY, cameraTargetY,
                nextSpawnCameraY, timeBonusInterval, timeBonusPoints, timeBonusAccumulator,
                collectibles, activeEffects, difficultyLevel, difficultyAccumulator, nextCollectibleSpawnY);
    }

    /** 每次调用都生成全新的可变副本，不暴露快照内部结构。 */
    public GameState toGameState() {
        GameState state = new GameState();
        Map<String, Player> players = new ConcurrentHashMap<>();
        this.players.forEach((k, v) -> players.put(k, v.toMutable()));
        state.setPlayers(players);
        List<Obstacle> mutableObstacles = new CopyOnWriteArrayList<>();
        for (ObstacleSnapshot o : obstacles) mutableObstacles.add(o.toMutable());
        state.setObstacles(mutableObstacles);
        List<Collectible> mutableCollectibles = new CopyOnWriteArrayList<>();
        for (CollectibleSnapshot c : collectibles) mutableCollectibles.add(c.toMutable());
        state.setCollectibles(mutableCollectibles);
        state.setActiveEffects(new CopyOnWriteArrayList<>(activeEffects));
        state.setPhase(phase);
        state.setFrames(frames);
        state.setCameraY(cameraY);
        state.setCameraTargetY(cameraTargetY);
        state.setNextSpawnCameraY(nextSpawnCameraY);
        state.setTimeBonusInterval(timeBonusInterval);
        state.setTimeBonusPoints(timeBonusPoints);
        state.setTimeBonusAccumulator(timeBonusAccumulator);
        state.setDifficultyLevel(difficultyLevel);
        state.setDifficultyAccumulator(difficultyAccumulator);
        state.setNextCollectibleSpawnY(nextCollectibleSpawnY);
        return state;
    }
}
