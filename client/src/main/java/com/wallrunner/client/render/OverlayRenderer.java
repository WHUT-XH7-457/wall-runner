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

/** 菜单与游戏结束覆盖层绘制。 */
public class OverlayRenderer {
public void drawMenuOverlay(GraphicsContext gc, GameSnapshot state, String mode) {
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFill(Color.web("rgba(0,0,0,0.7)"));
        gc.fillRect(0, 0, GameConstants.CANVAS_WIDTH, GameConstants.CANVAS_HEIGHT);
        gc.setFill(Color.web("#4ecca3"));
        gc.setFont(Font.font("Segoe UI Emoji", 28));
        gc.fillText("relay_host".equals(mode) ? "等待开始" : "墙间跑酷",
                GameConstants.CANVAS_WIDTH / 2, 260);
        gc.setFill(Color.web("white"));
        gc.setFont(Font.font("Segoe UI Emoji", 16));
        long count = state.players().values().stream().filter(PlayerSnapshot::active).count();
        gc.fillText("在线玩家: " + count + " 人", GameConstants.CANVAS_WIDTH / 2, 300);
        gc.fillText("点击或按跳跃键开始", GameConstants.CANVAS_WIDTH / 2, 330);
        if ("relay_host".equals(mode)) {
            gc.setFont(Font.font("Segoe UI Emoji", 14));
            gc.fillText("你是房主，其他玩家加入后即可开始", GameConstants.CANVAS_WIDTH / 2, 360);
        }
    }

public void drawGameOverOverlay(GraphicsContext gc, GameSnapshot state, boolean iAmDead, String mode) {
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFill(Color.web("rgba(0,0,0,0.7)"));
        gc.fillRect(0, 0, GameConstants.CANVAS_WIDTH, GameConstants.CANVAS_HEIGHT);
        gc.setFill(Color.web("#ff6b6b"));
        gc.setFont(Font.font("Segoe UI Emoji", 28));
        if (iAmDead && !"gameover".equals(state.phase())) {
            gc.fillText("你已死亡", GameConstants.CANVAS_WIDTH / 2, 240);
            gc.setFill(Color.web("white"));
            gc.setFont(Font.font("Segoe UI Emoji", 16));
            gc.fillText("可继续观战其他玩家", GameConstants.CANVAS_WIDTH / 2, 275);
            gc.setFont(Font.font("Segoe UI Emoji", 14));
            gc.fillText("等待房主重新开始下一局", GameConstants.CANVAS_WIDTH / 2, 305);
        } else {
            gc.fillText("relay_host".equals(mode) ? "游戏结束" : "全军覆没",
                    GameConstants.CANVAS_WIDTH / 2, 240);
            gc.setFill(Color.web("white"));
            gc.setFont(Font.font("Segoe UI Emoji", 18));
            PlayerSnapshot best = null;
            for (PlayerSnapshot p : state.players().values()) {
                if (best == null || p.score() > best.score()) best = p;
            }
            if (best != null) {
                gc.fillText("最高分: " + best.name() + " (" + best.score() + "分)",
                        GameConstants.CANVAS_WIDTH / 2, 280);
            }
            gc.setFont(Font.font("Segoe UI Emoji", 15));
            gc.fillText("点击或按跳跃键重新开始", GameConstants.CANVAS_WIDTH / 2, 320);
        }
    }
}
