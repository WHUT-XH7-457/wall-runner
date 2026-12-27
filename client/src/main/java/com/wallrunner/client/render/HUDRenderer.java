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

/** 分数、高度、生命、收集进度、技能与 FPS 绘制。 */
public class HUDRenderer {
    private long lastFpsTime = 0;
    private int frameCount = 0;
    private int currentFps = 0;

public void drawHUD(GraphicsContext gc, PlayerSnapshot me) {
        if (me == null) return;
        gc.setTextAlign(TextAlignment.LEFT);
        gc.setFill(Color.web("white"));
        gc.setFont(Font.font("Segoe UI Emoji", 18));
        String scoreText = "分数: " + me.score();
        if (me.highScore() > 0) {
            scoreText += " (最高: " + me.highScore() + ")";
        }
        gc.fillText(scoreText, 15, 28);

        int heightVal = (int) (-me.y() / 10);
        String heightText = "高度: " + heightVal;
        if (me.joinOffsetY() != 0) {
            // 开始高度使用与高度显示一致的坐标系符号（向上为正）
            int offsetVal = (int) (-me.joinOffsetY() / 10);
            heightText += " (开始于 " + offsetVal + ")";
        }
        gc.fillText(heightText, 15, 50);

        for (int i = 0; i < GameConstants.MAX_LIVES; i++) {
            gc.setFill(Color.web(me.lives() > i ? "#e94560" : "#444444"));
            CanvasShapes.drawHeart(gc, 14 + i * 32, 68, 24);
        }

        // 预留：金币显示
        if (me.coinsCollected() > 0) {
            gc.setFill(Color.web("#f1c40f"));
            gc.setFont(Font.font("Segoe UI Emoji", 14));
            gc.fillText("💰 " + me.coinsCollected(), 15, 100);
        }

        // 收集物进度显示 —— 形状与局内一致
        String cType = me.collectibleType();
        int cCount = me.collectibleCount();
        if (cType != null && !cType.isEmpty() && cCount > 0) {
            double hudY = me.coinsCollected() > 0 ? 118 : 100;
            gc.setFont(Font.font("Segoe UI Emoji", 14));
            String label;
            String color;
            switch (cType) {
                case "A" -> { label = "A"; color = "#f1c40f"; }
                case "B" -> { label = "B"; color = "#3498db"; }
                case "C" -> { label = "C"; color = "#e74c3c"; }
                default -> { label = cType; color = "#aaa"; }
            }
            // 绘制收集进度：已收集的用亮色+对应形状，未收集的用暗色轮廓
            for (int ci = 0; ci < 3; ci++) {
                double cx = 24 + ci * 24;
                double cy = hudY + 9;
                boolean collected = ci < cCount;
                gc.setFill(Color.web(collected ? color : "#444444"));
                gc.setStroke(Color.web(collected ? "#fff" : "#666"));
                gc.setLineWidth(1);
                switch (cType) {
                    case "A" -> {
                        // 星形（与局内一致）
                        CanvasShapes.drawStar(gc, cx, cy, 9, 4, 5);
                        if (!collected) CanvasShapes.drawStarStroke(gc, cx, cy, 9, 4, 5);
                    }
                    case "B" -> {
                        // 菱形（与局内一致）
                        gc.fillPolygon(
                            new double[]{cx, cx + 9, cx, cx - 9},
                            new double[]{cy - 9, cy, cy + 9, cy}, 4);
                        if (!collected) gc.strokePolygon(
                            new double[]{cx, cx + 9, cx, cx - 9},
                            new double[]{cy - 9, cy, cy + 9, cy}, 4);
                    }
                    case "C" -> {
                        // 圆形（与局内心形不同，HUD用圆形更紧凑）
                        gc.fillOval(cx - 9, cy - 9, 18, 18);
                        if (!collected) gc.strokeOval(cx - 9, cy - 9, 18, 18);
                    }
                    default -> {
                        gc.fillOval(cx - 9, cy - 9, 18, 18);
                        if (!collected) gc.strokeOval(cx - 9, cy - 9, 18, 18);
                    }
                }
                gc.setTextAlign(TextAlignment.LEFT);
                gc.setFill(Color.web(collected ? "#fff" : "#666"));
                gc.setFont(Font.font("Segoe UI Emoji", 10));
                gc.fillText(label, cx - 3, cy + 4);
            }
        }

        // 激活技能倒计时
        String activePower = me.activePowerUp();
        if (activePower != null && !activePower.isEmpty()) {
            double skillY = me.coinsCollected() > 0 ? 140 : 122;
            if (cType != null && !cType.isEmpty() && cCount > 0) skillY += 22;
            gc.setFont(Font.font("Segoe UI Emoji", 13));
            double remaining = me.powerUpTimer();
            switch (activePower) {
                case "A" -> {
                    gc.setFill(Color.web("#FF6B6B"));
                    gc.fillText("🛡️ 无敌 " + String.format("%.1f", remaining) + "s", 15, skillY);
                }
                case "B" -> {
                    gc.setFill(Color.web("#4ECDC4"));
                    gc.fillText("💨 加速 " + String.format("%.1f", remaining) + "s", 15, skillY);
                }
            }
        }

        if (me.spectator()) {
            gc.setTextAlign(TextAlignment.CENTER);
            gc.setFill(Color.web("rgba(255,255,255,0.8)"));
            gc.setFont(Font.font("Segoe UI Emoji", 14));
            gc.fillText("[旁观模式] 按跳跃切换视角", GameConstants.CANVAS_WIDTH / 2, GameConstants.CANVAS_HEIGHT - 20);
        }
    }

public void drawFPS(GraphicsContext gc) {
        frameCount++;
        long now = System.currentTimeMillis();
        if (now - lastFpsTime >= 1000) {
            currentFps = frameCount;
            frameCount = 0;
            lastFpsTime = now;
        }
        String fpsText = "FPS: " + currentFps;
        gc.setTextAlign(TextAlignment.LEFT);
        gc.setFill(Color.web("rgba(0,0,0,0.6)"));
        gc.fillRect(320, 4, 76, 20);
        gc.setFill(Color.web("#4ecca3"));
        gc.setFont(Font.font("Segoe UI Emoji", 12));
        gc.fillText(fpsText, 325, 18);
    }

    public void reset() {
        lastFpsTime = 0;
        frameCount = 0;
        currentFps = 0;
    }
}
