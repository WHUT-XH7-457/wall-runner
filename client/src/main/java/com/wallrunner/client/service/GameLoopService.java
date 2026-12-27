package com.wallrunner.client.service;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.util.Duration;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.util.function.Consumer;

/**
 * 基于 JavaFX Timeline 的 120 FPS 帧调度器；模拟固定步长与渲染由 FixedStepLoop 分离。
 * 原型作用域保证每次进入游戏拥有独立 Timeline，退出场景 stop 后不再回调。
 */
@Component
@Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
public class GameLoopService implements IGameLoop {

    private static final double FRAME_SECONDS = 1.0 / 120.0;
    private final Timeline timeline;
    private final FixedStepLoop fixedStepLoop = new FixedStepLoop(FRAME_SECONDS, 5);
    private Consumer<Double> onTick;
    private Runnable simulationStep;
    private Runnable renderFrame;

    public GameLoopService() {
        KeyFrame kf = new KeyFrame(Duration.millis(1000.0 / 120.0), e -> {
            if (simulationStep != null) {
                fixedStepLoop.onFrame(System.nanoTime(), simulationStep, renderFrame != null ? renderFrame : () -> {});
            } else if (onTick != null) {
                onTick.accept(FRAME_SECONDS);
            }
        });
        timeline = new Timeline(kf);
        timeline.setCycleCount(Timeline.INDEFINITE);
    }

    @Override
    public void setOnTick(Consumer<Double> callback) {
        this.onTick = callback;
        this.simulationStep = null;
    }

    @Override
    public void setStepCallbacks(Runnable simulationStep, Runnable renderFrame) {
        this.simulationStep = simulationStep;
        this.renderFrame = renderFrame;
        this.onTick = null;
    }

    @Override
    public void start() {
        fixedStepLoop.start();
        timeline.play();
    }

    @Override
    public void stop() {
        timeline.stop();
        fixedStepLoop.stop();
    }

    public boolean isRunning() {
        return fixedStepLoop.isRunning();
    }
}
