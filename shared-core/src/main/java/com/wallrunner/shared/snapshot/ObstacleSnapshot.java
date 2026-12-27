package com.wallrunner.shared.snapshot;

import com.wallrunner.shared.entity.Obstacle;
import java.util.List;

/** 不可变 Obstacle 快照。 */
public record ObstacleSnapshot(
        String id,
                double x,
                double y,
                double width,
                double height,
                String type,
                String side,
                int difficulty,
                String behavior,
                double moveSpeed,
                double moveRange,
                double phase) {
    public static ObstacleSnapshot from(Obstacle p) {
        return new ObstacleSnapshot(p.getId(), p.getX(), p.getY(), p.getWidth(), p.getHeight(), p.getType(), p.getSide(), p.getDifficulty(), p.getBehavior(), p.getMoveSpeed(), p.getMoveRange(), p.getPhase());
    }
    public Obstacle toMutable() {
        Obstacle p = new Obstacle();
        p.setId(id);
        p.setX(x);
        p.setY(y);
        p.setWidth(width);
        p.setHeight(height);
        p.setType(type);
        p.setSide(side);
        p.setDifficulty(difficulty);
        p.setBehavior(behavior);
        p.setMoveSpeed(moveSpeed);
        p.setMoveRange(moveRange);
        p.setPhase(phase);
        return p;
    }
}
