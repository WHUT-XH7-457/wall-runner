package com.wallrunner.shared.snapshot;

import com.wallrunner.shared.entity.Player;
import java.util.List;

/** 不可变 Player 快照。 */
public record PlayerSnapshot(
        String id,
                String name,
                String fillColor,
                String strokeColor,
                double strokeWidth,
                double x,
                double y,
                String side,
                boolean jumping,
                double vy,
                double width,
                double height,
                boolean active,
                int score,
                int lives,
                boolean blocked,
                boolean paused,
                double joinOffsetY,
                int timeBonusScore,
                int baseScore,
                int offlinePreservedScore,
                int highScore,
                double cameraY,
                double cameraTargetY,
                boolean invincible,
                double invincibleTimer,
                double rotationAngle,
                boolean knockedBack,
                double knockbackTimer,
                double targetRotation,
                boolean returningToWall,
                boolean disconnected,
                long lastPingTime,
                boolean pingAcknowledged,
                long offlineTime,
                boolean spectator,
                java.util.List<String> effects,
                java.util.List<String> skills,
                String activePowerUp,
                double powerUpTimer,
                int coinsCollected,
                int comboCount,
                String collectibleType,
                int collectibleCount) {
    public PlayerSnapshot {
        effects = List.copyOf(effects != null ? effects : List.of());
        skills = List.copyOf(skills != null ? skills : List.of());
    }
    public static PlayerSnapshot from(Player p) {
        return new PlayerSnapshot(p.getId(), p.getName(), p.getFillColor(), p.getStrokeColor(), p.getStrokeWidth(), p.getX(), p.getY(), p.getSide(), p.isJumping(), p.getVy(), p.getWidth(), p.getHeight(), p.isActive(), p.getScore(), p.getLives(), p.isBlocked(), p.isPaused(), p.getJoinOffsetY(), p.getTimeBonusScore(), p.getBaseScore(), p.getOfflinePreservedScore(), p.getHighScore(), p.getCameraY(), p.getCameraTargetY(), p.isInvincible(), p.getInvincibleTimer(), p.getRotationAngle(), p.isKnockedBack(), p.getKnockbackTimer(), p.getTargetRotation(), p.isReturningToWall(), p.isDisconnected(), p.getLastPingTime(), p.isPingAcknowledged(), p.getOfflineTime(), p.isSpectator(), (p.getEffects() != null ? p.getEffects() : List.of()), (p.getSkills() != null ? p.getSkills() : List.of()), p.getActivePowerUp(), p.getPowerUpTimer(), p.getCoinsCollected(), p.getComboCount(), p.getCollectibleType(), p.getCollectibleCount());
    }
    public Player toMutable() {
        Player p = new Player(id, name);
        p.setFillColor(fillColor);
        p.setStrokeColor(strokeColor);
        p.setStrokeWidth(strokeWidth);
        p.setX(x);
        p.setY(y);
        p.setSide(side);
        p.setJumping(jumping);
        p.setVy(vy);
        p.setWidth(width);
        p.setHeight(height);
        p.setActive(active);
        p.setScore(score);
        p.setLives(lives);
        p.setBlocked(blocked);
        p.setPaused(paused);
        p.setJoinOffsetY(joinOffsetY);
        p.setTimeBonusScore(timeBonusScore);
        p.setBaseScore(baseScore);
        p.setOfflinePreservedScore(offlinePreservedScore);
        p.setHighScore(highScore);
        p.setCameraY(cameraY);
        p.setCameraTargetY(cameraTargetY);
        p.setInvincible(invincible);
        p.setInvincibleTimer(invincibleTimer);
        p.setRotationAngle(rotationAngle);
        p.setKnockedBack(knockedBack);
        p.setKnockbackTimer(knockbackTimer);
        p.setTargetRotation(targetRotation);
        p.setReturningToWall(returningToWall);
        p.setDisconnected(disconnected);
        p.setLastPingTime(lastPingTime);
        p.setPingAcknowledged(pingAcknowledged);
        p.setOfflineTime(offlineTime);
        p.setSpectator(spectator);
        p.setEffects(effects);
        p.setSkills(skills);
        p.setActivePowerUp(activePowerUp);
        p.setPowerUpTimer(powerUpTimer);
        p.setCoinsCollected(coinsCollected);
        p.setComboCount(comboCount);
        p.setCollectibleType(collectibleType);
        p.setCollectibleCount(collectibleCount);
        return p;
    }
    public PlayerSnapshot withPosition(double newX, double newY) {
        return new PlayerSnapshot(id, name, fillColor, strokeColor, strokeWidth, newX, newY, side, jumping, vy, width, height, active, score, lives, blocked, paused, joinOffsetY, timeBonusScore, baseScore, offlinePreservedScore, highScore, cameraY, cameraTargetY, invincible, invincibleTimer, rotationAngle, knockedBack, knockbackTimer, targetRotation, returningToWall, disconnected, lastPingTime, pingAcknowledged, offlineTime, spectator, effects, skills, activePowerUp, powerUpTimer, coinsCollected, comboCount, collectibleType, collectibleCount);
    }
}
