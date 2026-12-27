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

/** 玩家主体、描边、拖尾、技能光环与头顶信息绘制。 */
public class PlayerRenderer {
public void drawPlayers(GraphicsContext gc, GameSnapshot state, double cameraY, String localPlayerId) {
        for (PlayerSnapshot p : state.players().values()) {
            if (!p.active()) continue;
            double sy = p.y() - cameraY;
            if (sy < -100 || sy > 700) continue;

            String fillColor = p.fillColor() != null && !p.fillColor().isEmpty()
                    ? p.fillColor() : "#4ecca3";
            String strokeColor = p.strokeColor() != null && !p.strokeColor().isEmpty()
                    ? p.strokeColor() : fillColor;

            boolean isMe = p.id().equals(localPlayerId);
            boolean isPaused = p.paused();
            boolean invincible = p.invincible();
            boolean knockedBack = p.knockedBack();
            double rotation = p.rotationAngle();

            gc.save();
            // 【修复】暂停玩家半透明（他人客机可见）
            if (isPaused) gc.setGlobalAlpha(0.4);

            if (p.jumping() && !knockedBack) {
                gc.setFill(Color.web(fillColor, 0.4));
                double tailX = "left".equals(p.side()) ? -12 : 12;
                gc.fillRect(p.x() + tailX, sy + 15, p.width(), p.height() - 25);
                gc.setFill(Color.web(fillColor, 0.15));
                gc.fillRect(p.x() + tailX * 1.8, sy + 25, p.width(), p.height() - 30);
            }

            // 无敌特效：彩色闪烁（彩虹色循环），所有无敌状态统一特效
            if (invincible && !isPaused) {
                double hue = (System.currentTimeMillis() / 40.0) % 360;
                // 彩虹填充光晕
                gc.setFill(Color.hsb(hue, 0.85, 1.0, 0.5));
                gc.fillRect(p.x() - 5, sy - 5, p.width() + 10, p.height() + 10);
                // 彩虹描边光环
                gc.setStroke(Color.hsb((hue + 180) % 360, 0.9, 1.0, 0.7));
                gc.setLineWidth(2.5);
                gc.strokeOval(p.x() - 8, sy - 8, p.width() + 16, p.height() + 16);
                // 玩家本体半透明闪烁
                double alpha = (System.currentTimeMillis() % 200 < 100) ? 0.4 : 0.85;
                gc.setGlobalAlpha(alpha);
            }

            // B×3 加速飞行：吹风粒子效果
            if ("B".equals(p.activePowerUp()) && !isPaused) {
                // 速度光环
                double windPhase = System.currentTimeMillis() / 100.0;
                gc.setStroke(Color.web("rgba(135,206,250,0.6)"));
                gc.setLineWidth(2);
                gc.strokeOval(p.x() - 3, sy - 3, p.width() + 6, p.height() + 6);
                // 风粒子拖尾 —— 修复方向和位置：拖尾在玩家后方（下方）
                for (int wi = 0; wi < 4; wi++) {
                    double windX = "left".equals(p.side()) 
                            ? p.x() - 10 - wi * 8 
                            : p.x() + p.width() + 5 + wi * 8;
                    double windY = sy + p.height() + 8 + wi * 6 + (Math.sin(windPhase + wi * 1.5) * 6);
                    double windAlpha = 0.7 - wi * 0.15;
                    gc.setGlobalAlpha(windAlpha);
                    gc.setFill(Color.web("#87CEFA"));
                    gc.fillOval(windX, windY, 5, 4);
                }
                gc.setGlobalAlpha(1.0);
            }

            // 击退旋转
            double centerX = p.x() + p.width() / 2;
            double centerY = sy + p.height() / 2;
            if (knockedBack && Math.abs(rotation) > 0.1) {
                gc.translate(centerX, centerY);
                gc.rotate(rotation);
                gc.translate(-centerX, -centerY);
            }

            // 绘制玩家主体
            gc.setFill(Color.web(fillColor));
            gc.fillRect(p.x(), sy, p.width(), p.height());

            // 其他玩家：普通可变颜色描边（跟随旋转）
            if (!isMe) {
                gc.setStroke(Color.web(strokeColor));
                gc.setLineWidth(p.strokeWidth());
                gc.strokeRect(p.x(), sy, p.width(), p.height());
            }

            // 恢复变换
            if (knockedBack && Math.abs(rotation) > 0.1) {
                gc.translate(centerX, centerY);
                gc.rotate(-rotation);
                gc.translate(-centerX, -centerY);
            }

            // 本地玩家：可变颜色发光描边（不跟随旋转，位置与原白色描边一致）
            if (isMe) {
                double sw = p.strokeWidth();
                // 外层光晕
                gc.setStroke(Color.web(strokeColor, 0.25));
                gc.setLineWidth(sw * 3);
                gc.strokeRect(p.x() - 2, sy - 2, p.width() + 4, p.height() + 4);
                // 中层光晕
                gc.setStroke(Color.web(strokeColor, 0.55));
                gc.setLineWidth(sw * 2);
                gc.strokeRect(p.x() - 2, sy - 2, p.width() + 4, p.height() + 4);
                // 内层实线描边
                gc.setStroke(Color.web(strokeColor, 0.9));
                gc.setLineWidth(sw);
                gc.strokeRect(p.x() - 2, sy - 2, p.width() + 4, p.height() + 4);
            }

            if (invincible && !isPaused) {
                gc.setGlobalAlpha(1.0);
            }

            // 眼睛
            gc.setFill(Color.web("#1a1a2e"));
            if ("left".equals(p.side())) {
                gc.fillRect(p.x() + 5, sy + 8, 6, 6);
                gc.fillRect(p.x() + 5, sy + 18, 6, 6);
            } else {
                gc.fillRect(p.x() + 19, sy + 8, 6, 6);
                gc.fillRect(p.x() + 19, sy + 18, 6, 6);
            }

            // 名字
            gc.setTextAlign(TextAlignment.CENTER);
            gc.setFill(Color.web(isPaused ? "rgba(255,255,255,0.6)" : "white"));
            gc.setFont(Font.font("Segoe UI Emoji", 11));
            String nameText = p.name() != null ? p.name() : "玩家";
            if (!p.active()) nameText += " [死亡]";
            if (p.disconnected()) nameText += " [离线]";
            gc.fillText(nameText, p.x() + p.width() / 2, sy - 8);

            // 【修复】暂停玩家头顶显示 "暂停" 标签
            if (isPaused) {
                gc.setFill(Color.web("rgba(255,255,255,0.8)"));
                gc.setFont(Font.font("Segoe UI Emoji", 10));
                gc.fillText("暂停", p.x() + p.width() / 2, sy - 20);
            }

            // 分数
            gc.setFont(Font.font("Segoe UI Emoji", 10));
            gc.setFill(Color.web("#aaa"));
            // 【修复】暂停玩家分数位置上移，避免与"暂停"标签重叠
            gc.fillText(p.score() + "分", p.x() + p.width() / 2, sy - (isPaused ? 32 : 18));

            // 激活技能光环（仅在非无敌状态下显示，避免与无敌彩虹特效重叠）
            if (p.activePowerUp() != null && !p.activePowerUp().isEmpty() && !invincible) {
                gc.setStroke(Color.web("#4ecca3", 0.5));
                gc.setLineWidth(2);
                gc.strokeOval(p.x() - 4, sy - 4, p.width() + 8, p.height() + 8);
            }

            gc.restore();
        }
    }
}
