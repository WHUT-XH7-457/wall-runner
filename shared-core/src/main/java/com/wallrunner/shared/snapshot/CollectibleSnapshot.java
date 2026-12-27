package com.wallrunner.shared.snapshot;

import com.wallrunner.shared.entity.Collectible;
import java.util.List;

/** 不可变 Collectible 快照。 */
public record CollectibleSnapshot(
        String id,
                double x,
                double y,
                double width,
                double height,
                String type,
                int value,
                boolean collected,
                double oscillationPhase,
                double glowIntensity,
                String effectOnCollect) {
    public static CollectibleSnapshot from(Collectible p) {
        return new CollectibleSnapshot(p.getId(), p.getX(), p.getY(), p.getWidth(), p.getHeight(), p.getType(), p.getValue(), p.isCollected(), p.getOscillationPhase(), p.getGlowIntensity(), p.getEffectOnCollect());
    }
    public Collectible toMutable() {
        Collectible p = new Collectible();
        p.setId(id);
        p.setX(x);
        p.setY(y);
        p.setWidth(width);
        p.setHeight(height);
        p.setType(type);
        p.setValue(value);
        p.setCollected(collected);
        p.setOscillationPhase(oscillationPhase);
        p.setGlowIntensity(glowIntensity);
        p.setEffectOnCollect(effectOnCollect);
        return p;
    }
}
