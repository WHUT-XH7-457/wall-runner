package com.wallrunner.shared.entity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * GameState 及其实体列表的显式深拷贝工具。
 * 所有字段逐一复制，不共享任何可变实体或内部列表引用。
 */
public final class GameStateCopier {
    private GameStateCopier() {}

    public static GameState deepCopy(GameState source) {
        if (source == null) return new GameState();
        GameState target = new GameState();
        Map<String, Player> players = new ConcurrentHashMap<>();
        if (source.getPlayers() != null) {
            for (Map.Entry<String, Player> entry : source.getPlayers().entrySet()) {
                players.put(entry.getKey(), copyPlayer(entry.getValue()));
            }
        }
        target.setPlayers(players);

        List<Obstacle> obstacles = new CopyOnWriteArrayList<>();
        if (source.getObstacles() != null) {
            for (Obstacle o : source.getObstacles()) obstacles.add(copyObstacle(o));
        }
        target.setObstacles(obstacles);

        List<Collectible> collectibles = new CopyOnWriteArrayList<>();
        if (source.getCollectibles() != null) {
            for (Collectible c : source.getCollectibles()) collectibles.add(copyCollectible(c));
        }
        target.setCollectibles(collectibles);
        target.setActiveEffects(new CopyOnWriteArrayList<>(source.getActiveEffects() != null
                ? source.getActiveEffects() : List.of()));

        target.setPhase(source.getPhase());
        target.setFrames(source.getFrames());
        target.setCameraY(source.getCameraY());
        target.setCameraTargetY(source.getCameraTargetY());
        target.setNextSpawnCameraY(source.getNextSpawnCameraY());
        target.setTimeBonusInterval(source.getTimeBonusInterval());
        target.setTimeBonusPoints(source.getTimeBonusPoints());
        target.setTimeBonusAccumulator(source.getTimeBonusAccumulator());
        target.setDifficultyLevel(source.getDifficultyLevel());
        target.setDifficultyAccumulator(source.getDifficultyAccumulator());
        target.setNextCollectibleSpawnY(source.getNextCollectibleSpawnY());
        return target;
    }

    public static Player copyPlayer(Player p) {
        if (p == null) return null;
        Player c = new Player(p.getId(), p.getName());
        c.setFillColor(p.getFillColor());
        c.setStrokeColor(p.getStrokeColor());
        c.setStrokeWidth(p.getStrokeWidth());
        c.setX(p.getX());
        c.setY(p.getY());
        c.setSide(p.getSide());
        c.setJumping(p.isJumping());
        c.setVy(p.getVy());
        c.setWidth(p.getWidth());
        c.setHeight(p.getHeight());
        c.setActive(p.isActive());
        c.setScore(p.getScore());
        c.setLives(p.getLives());
        c.setBlocked(p.isBlocked());
        c.setPaused(p.isPaused());
        c.setJoinOffsetY(p.getJoinOffsetY());
        c.setTimeBonusScore(p.getTimeBonusScore());
        c.setBaseScore(p.getBaseScore());
        c.setOfflinePreservedScore(p.getOfflinePreservedScore());
        c.setHighScore(p.getHighScore());
        c.setCameraY(p.getCameraY());
        c.setCameraTargetY(p.getCameraTargetY());
        c.setInvincible(p.isInvincible());
        c.setInvincibleTimer(p.getInvincibleTimer());
        c.setRotationAngle(p.getRotationAngle());
        c.setKnockedBack(p.isKnockedBack());
        c.setKnockbackTimer(p.getKnockbackTimer());
        c.setTargetRotation(p.getTargetRotation());
        c.setReturningToWall(p.isReturningToWall());
        c.setDisconnected(p.isDisconnected());
        c.setLastPingTime(p.getLastPingTime());
        c.setPingAcknowledged(p.isPingAcknowledged());
        c.setOfflineTime(p.getOfflineTime());
        c.setSpectator(p.isSpectator());
        c.setEffects(new ArrayList<>(p.getEffects() != null ? p.getEffects() : List.of()));
        c.setSkills(new ArrayList<>(p.getSkills() != null ? p.getSkills() : List.of()));
        c.setActivePowerUp(p.getActivePowerUp());
        c.setPowerUpTimer(p.getPowerUpTimer());
        c.setCoinsCollected(p.getCoinsCollected());
        c.setComboCount(p.getComboCount());
        c.setCollectibleType(p.getCollectibleType());
        c.setCollectibleCount(p.getCollectibleCount());
        return c;
    }

    public static Obstacle copyObstacle(Obstacle o) {
        if (o == null) return null;
        Obstacle c = new Obstacle();
        c.setId(o.getId());
        c.setX(o.getX());
        c.setY(o.getY());
        c.setWidth(o.getWidth());
        c.setHeight(o.getHeight());
        c.setType(o.getType());
        c.setSide(o.getSide());
        c.setDifficulty(o.getDifficulty());
        c.setBehavior(o.getBehavior());
        c.setMoveSpeed(o.getMoveSpeed());
        c.setMoveRange(o.getMoveRange());
        c.setPhase(o.getPhase());
        return c;
    }

    public static Collectible copyCollectible(Collectible item) {
        if (item == null) return null;
        Collectible c = new Collectible();
        c.setId(item.getId());
        c.setX(item.getX());
        c.setY(item.getY());
        c.setWidth(item.getWidth());
        c.setHeight(item.getHeight());
        c.setType(item.getType());
        c.setValue(item.getValue());
        c.setCollected(item.isCollected());
        c.setOscillationPhase(item.getOscillationPhase());
        c.setGlowIntensity(item.getGlowIntensity());
        c.setEffectOnCollect(item.getEffectOnCollect());
        return c;
    }

    public static Map<String, Player> copyPlayers(Map<String, Player> players) {
        Map<String, Player> copy = new LinkedHashMap<>();
        if (players != null) {
            players.forEach((k, v) -> copy.put(k, copyPlayer(v)));
        }
        return copy;
    }
}
