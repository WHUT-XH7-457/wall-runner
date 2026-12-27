package com.wallrunner.server.service;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 模拟循环执行门卫：非重入、停止后拒绝执行；与 Spring 定时器解耦，测试可手动驱动。
 */
public class SimulationRunner {
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final AtomicBoolean executing = new AtomicBoolean(false);
    private long completedTicks;

    public boolean runOnce(Runnable tickAction) {
        if (!running.get() || !executing.compareAndSet(false, true)) return false;
        try {
            tickAction.run();
            completedTicks++;
            return true;
        } finally {
            executing.set(false);
        }
    }

    public void stop() {
        running.set(false);
    }

    public boolean isRunning() { return running.get(); }
    public long getCompletedTicks() { return completedTicks; }
}
