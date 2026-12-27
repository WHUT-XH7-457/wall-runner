package com.wallrunner.client.service;

import com.wallrunner.client.render.EffectRenderer;
import com.wallrunner.client.render.HUDRenderer;
import com.wallrunner.client.render.IndicatorRenderer;
import com.wallrunner.client.render.OverlayRenderer;
import com.wallrunner.client.render.PlayerRenderer;
import com.wallrunner.client.render.WorldRenderer;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.snapshot.GameSnapshot;
import com.wallrunner.shared.snapshot.PlayerSnapshot;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

/**
 * 统一渲染入口：按原顺序编排 World → Effect → Player → Indicator → HUD/FPS → Overlay。
 * 每帧外层 save/restore 保证 GraphicsContext 状态隔离；原型作用域避免特效/FPS 跨局残留。
 */
@Component
@Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
public class GameRenderer implements IRenderer {
    private Canvas canvas;
    private GraphicsContext gc;

    private final WorldRenderer worldRenderer = new WorldRenderer();
    private final EffectRenderer effectRenderer = new EffectRenderer();
    private final PlayerRenderer playerRenderer = new PlayerRenderer();
    private final IndicatorRenderer indicatorRenderer = new IndicatorRenderer();
    private final HUDRenderer hudRenderer = new HUDRenderer();
    private final OverlayRenderer overlayRenderer = new OverlayRenderer();

    @Override
    public void bindCanvas(Canvas canvas) {
        this.canvas = canvas;
        this.gc = canvas != null ? canvas.getGraphicsContext2D() : null;
    }

    public void unbindCanvas() {
        this.gc = null;
        this.canvas = null;
        clearEffects();
    }

    @Override
    public void render(GameState state, String mode, double renderCameraY, boolean showFps, String localPlayerId) {
        render(state != null ? GameSnapshot.from(state, state.getFrames()) : null,
                mode, renderCameraY, showFps, localPlayerId);
    }

    @Override
    public void render(GameSnapshot state, String mode, double renderCameraY, boolean showFps, String localPlayerId) {
        if (gc == null || state == null) return;
        double w = canvas.getWidth();
        double h = canvas.getHeight();

        gc.save();
        try {
            gc.setFill(Color.web("#16213e"));
            gc.fillRect(0, 0, w, h);

            worldRenderer.drawWalls(gc, renderCameraY);
            worldRenderer.drawObstacles(gc, state, renderCameraY);
            worldRenderer.drawCollectibles(gc, state, renderCameraY);
            effectRenderer.drawParticles(gc, renderCameraY);
            playerRenderer.drawPlayers(gc, state, renderCameraY, localPlayerId);
            indicatorRenderer.drawOffScreenIndicators(gc, state, renderCameraY, localPlayerId);

            PlayerSnapshot me = state.players().get(localPlayerId);
            hudRenderer.drawHUD(gc, me);
            if (showFps) hudRenderer.drawFPS(gc);

            if ("menu".equals(state.phase())) {
                overlayRenderer.drawMenuOverlay(gc, state, mode);
            } else if ("gameover".equals(state.phase())) {
                overlayRenderer.drawGameOverOverlay(gc, state, me != null && !me.active(), mode);
            }
        } finally {
            gc.restore();
        }
    }

    @Override
    public void spawnJumpParticles(double x, double y, String side, double width, double height) {
        effectRenderer.spawnJumpParticles(x, y, side, width, height);
    }

    public void clearEffects() {
        effectRenderer.clear();
        hudRenderer.reset();
    }
}
