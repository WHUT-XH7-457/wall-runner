package com.wallrunner.client.render;

import com.wallrunner.shared.constants.GameConstants;
import com.wallrunner.shared.snapshot.*;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** 跳跃尾迹粒子的生成、更新与绘制。 */
public class EffectRenderer {
    private static final class Particle {
        double x, y, vx, vy, life, decay, size;
        String color;
    }

    private final List<Particle> particles = new ArrayList<>();
    private final java.util.Random random = new java.util.Random();

public void spawnJumpParticles(double x, double y, String side, double width, double height) {
        int count = 8;
        double baseVx = "left".equals(side) ? -2.5 : 2.5;
        for (int i = 0; i < count; i++) {
            Particle p = new Particle();
            // 从玩家底部中心附近生成，避免错位
            p.x = x + width / 2 + (random.nextDouble() - 0.5) * 10;
            p.y = y + height;
            p.vx = baseVx * (random.nextDouble() * 1.5 + 0.5);
            p.vy = random.nextDouble() * -3 - 0.5;
            p.life = 1.0;
            p.decay = 0.02 + random.nextDouble() * 0.03;
            p.size = 2 + random.nextDouble() * 3;
            p.color = "left".equals(side) ? "#e94560" : "#3498db";
            particles.add(p);
        }
    }

public void drawParticles(GraphicsContext gc, double cameraY) {
        Iterator<Particle> it = particles.iterator();
        while (it.hasNext()) {
            Particle p = it.next();
            p.x += p.vx;
            p.y += p.vy;
            p.vy += 0.15;
            p.life -= p.decay;
            if (p.life <= 0) { it.remove(); continue; }
            double sy = p.y - cameraY;
            gc.setGlobalAlpha(p.life);
            gc.setFill(Color.web(p.color));
            gc.fillOval(p.x - p.size, sy - p.size, p.size * 2, p.size * 2);
        }
        gc.setGlobalAlpha(1.0);
    }

    public void clear() { particles.clear(); }
    public int particleCount() { return particles.size(); }
}
