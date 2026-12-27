package com.wallrunner.client.service;

/**
 * 固定模拟步长与独立渲染帧调度（纯 Java，不依赖 JavaFX，可直接测试）。
 */
public class FixedStepLoop {
    private final double stepSeconds;
    private final int maxCatchUpTicks;
    private long lastFrameNanos = -1L;
    private double accumulator;
    private volatile boolean running;

    public FixedStepLoop(double stepSeconds, int maxCatchUpTicks) {
        if (stepSeconds <= 0 || Double.isNaN(stepSeconds)) throw new IllegalArgumentException("stepSeconds must be > 0");
        this.stepSeconds = stepSeconds;
        this.maxCatchUpTicks = Math.max(1, maxCatchUpTicks);
    }

    public void start() {
        running = true;
        lastFrameNanos = -1L;
        accumulator = 0.0;
    }

    public void stop() {
        running = false;
        lastFrameNanos = -1L;
        accumulator = 0.0;
    }

    public boolean isRunning() { return running; }

    public void onFrame(long nowNanos, Runnable simulationStep, Runnable renderFrame) {
        if (!running) return;
        if (lastFrameNanos < 0) {
            lastFrameNanos = nowNanos;
            renderFrame.run();
            return;
        }
        double elapsedSeconds = Math.max(0.0, (nowNanos - lastFrameNanos) / 1_000_000_000.0);
        lastFrameNanos = nowNanos;
        accumulator = Math.min(accumulator + elapsedSeconds, stepSeconds * maxCatchUpTicks);
        int steps = 0;
        while (accumulator + 1e-12 >= stepSeconds && steps < maxCatchUpTicks) {
            simulationStep.run();
            accumulator -= stepSeconds;
            steps++;
        }
        renderFrame.run();
    }
}
