package com.wallrunner.client.service;

import java.util.function.Consumer;

/**
 * 游戏循环接口。onTick 回调参数单位为秒（重构后统一秒制）。
 */
public interface IGameLoop {
    void setOnTick(Consumer<Double> callback);
    void start();
    void stop();

    /** 固定模拟步与渲染帧分离回调；默认实现保证自定义假循环也可驱动两者。 */
    default void setStepCallbacks(Runnable simulationStep, Runnable renderFrame) {
        setOnTick(seconds -> {
            simulationStep.run();
            renderFrame.run();
        });
    }
}
