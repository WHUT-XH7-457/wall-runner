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

/** 墙壁、障碍物与可收集物绘制；保持原顺序与坐标变换。 */
public class WorldRenderer {
public void drawWalls(GraphicsContext gc, double cameraY) {
        double wallTop = cameraY - 200;
        double wallHeight = GameConstants.CANVAS_HEIGHT + 400;

        gc.setFill(Color.web("#0f3460"));
        gc.fillRect(0, wallTop - cameraY, GameConstants.WALL_WIDTH, wallHeight);
        gc.fillRect(GameConstants.CANVAS_WIDTH - GameConstants.WALL_WIDTH, wallTop - cameraY,
                GameConstants.WALL_WIDTH, wallHeight);

        int startRow = (int) Math.floor((cameraY - 100) / GameConstants.BRICK_H);
        int endRow = (int) Math.floor((cameraY + GameConstants.CANVAS_HEIGHT + 100) / GameConstants.BRICK_H);
        for (int row = startRow; row <= endRow; row++) {
            double worldY = row * GameConstants.BRICK_H;
            double screenY = worldY - cameraY;
            double offsetX = (row % 2 == 0) ? 0 : GameConstants.BRICK_W / 2;
            int cols = (int) Math.ceil(GameConstants.WALL_WIDTH / GameConstants.BRICK_W) + 1;
            for (int col = -1; col < cols; col++) {
                double x = col * GameConstants.BRICK_W + offsetX;
                if (x >= 0 && x + GameConstants.BRICK_W <= GameConstants.WALL_WIDTH) {
                    String color = ((row + col) % 2 == 0) ? "#1a5276" : "#2471a3";
                    gc.setFill(Color.web(color));
                    gc.fillRect(x, screenY, GameConstants.BRICK_W - 2, GameConstants.BRICK_H - 2);
                    gc.setStroke(Color.web("#0a2a4a"));
                    gc.setLineWidth(1);
                    gc.strokeRect(x, screenY, GameConstants.BRICK_W - 2, GameConstants.BRICK_H - 2);
                }
                double rx = GameConstants.CANVAS_WIDTH - GameConstants.WALL_WIDTH + x;
                if (rx >= GameConstants.CANVAS_WIDTH - GameConstants.WALL_WIDTH && rx + GameConstants.BRICK_W <= GameConstants.CANVAS_WIDTH) {
                    String color = ((row + col) % 2 == 0) ? "#1a5276" : "#2471a3";
                    gc.setFill(Color.web(color));
                    gc.fillRect(rx, screenY, GameConstants.BRICK_W - 2, GameConstants.BRICK_H - 2);
                    gc.setStroke(Color.web("#0a2a4a"));
                    gc.setLineWidth(1);
                    gc.strokeRect(rx, screenY, GameConstants.BRICK_W - 2, GameConstants.BRICK_H - 2);
                }
            }
        }

        gc.setStroke(Color.web("#e94560"));
        gc.setLineWidth(2);
        gc.strokeLine(GameConstants.WALL_WIDTH, 0, GameConstants.WALL_WIDTH, GameConstants.CANVAS_HEIGHT);
        gc.strokeLine(GameConstants.CANVAS_WIDTH - GameConstants.WALL_WIDTH, 0,
                GameConstants.CANVAS_WIDTH - GameConstants.WALL_WIDTH, GameConstants.CANVAS_HEIGHT);
    }

public void drawObstacles(GraphicsContext gc, GameSnapshot state, double cameraY) {
        for (ObstacleSnapshot obs : state.obstacles()) {
            double sy = obs.y() - cameraY;
            if (sy < -200 || sy > 800) continue;
            if ("wall_spike".equals(obs.type())) {
                gc.setFill(Color.web("#c0392b"));
                if ("left".equals(obs.side())) {
                    gc.fillPolygon(
                            new double[]{obs.x(), obs.x() + obs.width(), obs.x()},
                            new double[]{sy, sy + obs.height() / 2, sy + obs.height()}, 3);
                } else {
                    gc.fillPolygon(
                            new double[]{obs.x() + obs.width(), obs.x(), obs.x() + obs.width()},
                            new double[]{sy, sy + obs.height() / 2, sy + obs.height()}, 3);
                }
                gc.setStroke(Color.web("#922b21"));
                gc.setLineWidth(2);
                if ("left".equals(obs.side())) {
                    gc.strokePolygon(
                            new double[]{obs.x(), obs.x() + obs.width(), obs.x()},
                            new double[]{sy, sy + obs.height() / 2, sy + obs.height()}, 3);
                } else {
                    gc.strokePolygon(
                            new double[]{obs.x() + obs.width(), obs.x(), obs.x() + obs.width()},
                            new double[]{sy, sy + obs.height() / 2, sy + obs.height()}, 3);
                }
            } else {
                gc.setFill(Color.web("#ff6b6b"));
                gc.fillRect(obs.x(), sy, obs.width(), obs.height());
                gc.setStroke(Color.web("#c0392b"));
                gc.setLineWidth(2);
                gc.strokeRect(obs.x(), sy, obs.width(), obs.height());
            }
        }
    }

public void drawCollectibles(GraphicsContext gc, GameSnapshot state, double cameraY) {
        long time = System.currentTimeMillis();
        for (CollectibleSnapshot c : state.collectibles()) {
            if (c.collected()) continue;
            double sy = c.y() - cameraY;
            if (sy < -50 || sy > 650) continue;

            // 浮动效果
            double floatY = sy + Math.sin(time / 300.0 + c.oscillationPhase()) * 3;
            double cx = c.x() + c.width() / 2;
            double cy = floatY + c.height() / 2;

            switch (c.type()) {
                case "A" -> {
                    // A收集物：金色星形，彩虹发光
                    double glowPulse = 0.4 + 0.3 * Math.sin(time / 200.0 + c.oscillationPhase());
                    // 外发光
                    gc.setGlobalAlpha(glowPulse);
                    gc.setFill(Color.web("#ff6b6b"));
                    gc.fillOval(c.x() - 6, floatY - 6, c.width() + 12, c.height() + 12);
                    gc.setGlobalAlpha(1.0);
                    // 星形主体
                    gc.setFill(Color.web("#f1c40f"));
                    CanvasShapes.drawStar(gc, cx, cy, c.width() / 2, c.width() / 4, 5);
                    gc.setStroke(Color.web("#e67e22"));
                    gc.setLineWidth(1.5);
                    CanvasShapes.drawStarStroke(gc, cx, cy, c.width() / 2, c.width() / 4, 5);
                    // 标签
                    gc.setFill(Color.web("#fff"));
                    gc.setFont(Font.font("Segoe UI Emoji", 10));
                    gc.setTextAlign(TextAlignment.CENTER);
                    gc.fillText("A", cx, cy + 4);
                }
                case "B" -> {
                    // B收集物：蓝色菱形，风圈效果
                    double glowPulse = 0.4 + 0.3 * Math.sin(time / 250.0 + c.oscillationPhase());
                    // 外发光
                    gc.setGlobalAlpha(glowPulse);
                    gc.setFill(Color.web("#3498db"));
                    gc.fillOval(c.x() - 6, floatY - 6, c.width() + 12, c.height() + 12);
                    gc.setGlobalAlpha(1.0);
                    // 菱形主体
                    gc.setFill(Color.web("#3498db"));
                    gc.fillPolygon(
                            new double[]{cx, cx + c.width() / 2, cx, cx - c.width() / 2},
                            new double[]{floatY, cy, floatY + c.height(), cy}, 4);
                    gc.setStroke(Color.web("#2980b9"));
                    gc.setLineWidth(1.5);
                    gc.strokePolygon(
                            new double[]{cx, cx + c.width() / 2, cx, cx - c.width() / 2},
                            new double[]{floatY, cy, floatY + c.height(), cy}, 4);
                    // 标签
                    gc.setFill(Color.web("#fff"));
                    gc.setFont(Font.font("Segoe UI Emoji", 10));
                    gc.setTextAlign(TextAlignment.CENTER);
                    gc.fillText("B", cx, cy + 4);
                }
                case "C" -> {
                    // C收集物：红色心形，生命光环
                    double glowPulse = 0.4 + 0.3 * Math.sin(time / 180.0 + c.oscillationPhase());
                    // 外发光
                    gc.setGlobalAlpha(glowPulse);
                    gc.setFill(Color.web("#e74c3c"));
                    gc.fillOval(c.x() - 6, floatY - 6, c.width() + 12, c.height() + 12);
                    gc.setGlobalAlpha(1.0);
                    // 圆形主体
                    gc.setFill(Color.web("#e74c3c"));
                    gc.fillOval(c.x(), floatY, c.width(), c.height());
                    gc.setStroke(Color.web("#c0392b"));
                    gc.setLineWidth(1.5);
                    gc.strokeOval(c.x(), floatY, c.width(), c.height());
                    // 标签
                    gc.setFill(Color.web("#fff"));
                    gc.setFont(Font.font("Segoe UI Emoji", 10));
                    gc.setTextAlign(TextAlignment.CENTER);
                    gc.fillText("C", cx, cy + 4);
                }
                case "coin" -> {
                    gc.setFill(Color.web("#f1c40f"));
                    gc.fillOval(c.x(), floatY, c.width(), c.height());
                    gc.setStroke(Color.web("#d4ac0d"));
                    gc.setLineWidth(1);
                    gc.strokeOval(c.x(), floatY, c.width(), c.height());
                }
                case "gem" -> {
                    gc.setFill(Color.web("#9b59b6"));
                    gc.fillPolygon(
                            new double[]{cx, cx + c.width() / 2, cx, cx - c.width() / 2},
                            new double[]{floatY, cy, floatY + c.height(), cy}, 4);
                }
                case "powerup", "shield" -> {
                    gc.setFill(Color.web("#4ecca3", 0.6));
                    gc.fillOval(c.x() - 2, floatY - 2, c.width() + 4, c.height() + 4);
                    gc.setFill(Color.web("#fff"));
                    gc.fillOval(c.x(), floatY, c.width(), c.height());
                }
                default -> {
                    gc.setFill(Color.web("#aaa"));
                    gc.fillRect(c.x(), floatY, c.width(), c.height());
                }
            }
        }
    }
}
