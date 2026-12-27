package com.wallrunner.client.service;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class FixedStepLoopTest {
    @Test
    void fixedSimulationAndIndependentRenderRespectCatchUpLimit() {
        FixedStepLoop loop = new FixedStepLoop(0.01, 3);
        loop.start();
        AtomicInteger sim = new AtomicInteger();
        AtomicInteger render = new AtomicInteger();

        loop.onFrame(1_000_000_000L, sim::incrementAndGet, render::incrementAndGet);
        assertEquals(0, sim.get());
        assertEquals(1, render.get());

        loop.onFrame(1_020_000_000L, sim::incrementAndGet, render::incrementAndGet);
        assertEquals(2, sim.get(), "20ms / 10ms = 2 个固定模拟步");
        assertEquals(2, render.get(), "渲染帧独立只画一次");

        loop.onFrame(2_000_000_000L, sim::incrementAndGet, render::incrementAndGet);
        assertEquals(5, sim.get(), "近 1 秒卡顿最多补偿 3 个固定步，防止螺旋积压");
        assertEquals(3, render.get());

        loop.stop();
        loop.onFrame(3_000_000_000L, sim::incrementAndGet, render::incrementAndGet);
        assertEquals(5, sim.get());
        assertEquals(3, render.get(), "停止后不再模拟或渲染");
    }
}
