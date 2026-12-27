package com.wallrunner.client.service;

import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.snapshot.GameSnapshot;
import javafx.scene.canvas.Canvas;

/**
 * 渲染器接口。
 * 
 * UML 建模意义：展示渲染管线的抽象，便于策略替换（如 OpenGL / Vulkan）。
 */
public interface IRenderer {
    void bindCanvas(Canvas canvas);
    void render(GameState state, String mode, double renderCameraY, boolean showFps, String localPlayerId);
    default void render(GameSnapshot snapshot, String mode, double renderCameraY, boolean showFps, String localPlayerId) {
        render(snapshot != null ? snapshot.toGameState() : null, mode, renderCameraY, showFps, localPlayerId);
    }
    void spawnJumpParticles(double x, double y, String side, double width, double height);
}
