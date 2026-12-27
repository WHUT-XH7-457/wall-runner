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

/** 屏幕外上下方玩家距离指示气泡。 */
public class IndicatorRenderer {
public void drawOffScreenIndicators(GraphicsContext gc, GameSnapshot state, double cameraY, String localPlayerId) {
        PlayerSnapshot me = state.players().get(localPlayerId);
        if (me == null || !me.active()) return;

        double myY = me.y();
        // screen boundaries: cameraY ~ cameraY + CANVAS_HEIGHT

        // 收集屏幕外的玩家
        List<PlayerSnapshot> above = new ArrayList<>();
        List<PlayerSnapshot> below = new ArrayList<>();

        for (PlayerSnapshot p : state.players().values()) {
            if (!p.active() || p.id().equals(localPlayerId)) continue;
            if (p.paused()) continue; // 暂停玩家不显示指示器
            double sy = p.y() - cameraY;
            if (sy < -20) {
                above.add(p);
            } else if (sy > GameConstants.CANVAS_HEIGHT + 20) {
                below.add(p);
            }
        }

        // 按距离排序
        above.sort((a, b) -> Double.compare(Math.abs(a.y() - myY), Math.abs(b.y() - myY)));
        below.sort((a, b) -> Double.compare(Math.abs(a.y() - myY), Math.abs(b.y() - myY)));

        // 绘制上方指示器（领先玩家）
        if (!above.isEmpty()) {
            drawIndicatorBubble(gc, above, myY, true);
        }
        // 绘制下方指示器（落后玩家）
        if (!below.isEmpty()) {
            drawIndicatorBubble(gc, below, myY, false);
        }
    }

private void drawIndicatorBubble(GraphicsContext gc, List<PlayerSnapshot> players, double myY, boolean isAbove) {
        gc.save();
        gc.setFont(Font.font("Segoe UI Emoji", 10));

        // 构建气泡文本
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(players.size(), 3); i++) {
            PlayerSnapshot p = players.get(i);
            if (i > 0) sb.append("  ");
            sb.append(p.name());
            int dist = (int) (Math.abs(p.y() - myY) / 10.0);
            sb.append(" ").append(dist).append("m");
        }
        if (players.size() > 3) {
            sb.append(" +").append(players.size() - 3);
        }
        String text = sb.toString();

        // 测量文本宽度
        javafx.scene.text.Text measure = new javafx.scene.text.Text(text);
        measure.setFont(Font.font("Segoe UI Emoji", 10));
        double textWidth = measure.getLayoutBounds().getWidth();
        double paddingX = 12;
        double bubbleW = textWidth + paddingX * 2;
        double bubbleH = 22;
        double bubbleX = (GameConstants.CANVAS_WIDTH - bubbleW) / 2;
        double bubbleY = isAbove ? 20 : GameConstants.CANVAS_HEIGHT - bubbleH - 20;

        // 绘制气泡背景
        gc.setFill(Color.web("rgba(15,52,96,0.85)"));
        gc.fillRoundRect(bubbleX, bubbleY, bubbleW, bubbleH, 8, 8);
        gc.setStroke(Color.web("rgba(78,204,163,0.5)"));
        gc.setLineWidth(1);
        gc.strokeRoundRect(bubbleX, bubbleY, bubbleW, bubbleH, 8, 8);

        // 绘制箭头
        double arrowSize = 6;
        double arrowX = GameConstants.CANVAS_WIDTH / 2;
        if (isAbove) {
            // 上方气泡：箭头向上指（指向屏幕外的领先玩家）
            gc.setFill(Color.web("#4ecca3"));
            gc.fillPolygon(
                new double[]{arrowX - arrowSize, arrowX + arrowSize, arrowX},
                new double[]{bubbleY - 2, bubbleY - 2, bubbleY - 2 - arrowSize}, 3);
        } else {
            // 下方气泡：箭头向下指（指向屏幕外的落后玩家）
            gc.setFill(Color.web("#e94560"));
            gc.fillPolygon(
                new double[]{arrowX - arrowSize, arrowX + arrowSize, arrowX},
                new double[]{bubbleY + bubbleH + 2, bubbleY + bubbleH + 2, bubbleY + bubbleH + 2 + arrowSize}, 3);
        }

        // 绘制文本（必须显式设置左对齐，避免继承其他绘制状态的CENTER对齐导致错位）
        gc.setTextAlign(TextAlignment.LEFT);
        gc.setFill(Color.web("white"));
        gc.fillText(text, bubbleX + paddingX, bubbleY + bubbleH - 6);

        gc.restore();
    }
}
