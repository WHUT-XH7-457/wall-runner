package com.wallrunner.shared.event;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class GameEventBusLifecycleTest {
    @Test
    void sessionsHaveIsolatedBusesAndSubscriptionHandleUnsubscribes() {
        GameEventBus bus1 = new GameEventBus();
        GameEventBus bus2 = new GameEventBus();
        AtomicInteger c1 = new AtomicInteger();
        AtomicInteger c2 = new AtomicInteger();
        var sub1 = bus1.subscribeWithHandle(GameEvent.EventType.PLAYER_JUMP, e -> c1.incrementAndGet());
        bus2.subscribe(GameEvent.EventType.PLAYER_JUMP, e -> c2.incrementAndGet());

        bus1.publish(new PlayerJumpEvent("p", 0, 0, "left"));
        assertEquals(1, c1.get());
        assertEquals(0, c2.get(), "另一个会话的事件总线不得收到本总线事件");

        sub1.close();
        sub1.close();
        bus1.publish(new PlayerJumpEvent("p", 0, 0, "left"));
        assertEquals(1, c1.get());
        assertFalse(sub1.isActive());
        assertEquals(0, bus1.listenerCount(GameEvent.EventType.PLAYER_JUMP));

        bus1.close();
        assertThrows(IllegalStateException.class,
                () -> bus1.subscribe(GameEvent.EventType.SCORE_CHANGE, e -> {}));
        bus2.close();
    }

    @Test
    void strongSubscriptionDoesNotRequireCallerToRetainLambdaReference() throws Exception {
        GameEventBus bus = new GameEventBus();
        AtomicInteger count = new AtomicInteger();
        bus.subscribe(GameEvent.EventType.SCORE_CHANGE, e -> count.incrementAndGet());
        System.gc();
        Thread.sleep(20);
        bus.publish(new ScoreChangeEvent("p1", 10, 10));
        assertEquals(1, count.get());
        bus.close();
    }

    @Test
    void concurrentPublishSubscribeAndUnsubscribeIsSafe() throws Exception {
        GameEventBus bus = new GameEventBus();
        ExecutorService pool = Executors.newFixedThreadPool(6);
        CountDownLatch start = new CountDownLatch(1);
        for (int t = 0; t < 3; t++) {
            pool.submit(() -> {
                start.await();
                Consumer<GameEvent> listener = e -> {};
                for (int i = 0; i < 2000; i++) {
                    bus.subscribe(GameEvent.EventType.COLLISION_PLAYER, listener);
                    bus.unsubscribe(GameEvent.EventType.COLLISION_PLAYER, listener);
                }
                return null;
            });
        }
        for (int t = 0; t < 3; t++) {
            pool.submit(() -> {
                start.await();
                for (int i = 0; i < 5000; i++) {
                    bus.publish(new CollisionEvent("t", "a", "b", CollisionEvent.CollisionType.PLAYER_PLAYER));
                }
                return null;
            });
        }
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS), "并发订阅/发布不得死锁或抛并发修改异常");
        bus.close();
        assertEquals(0, bus.listenerCount(GameEvent.EventType.COLLISION_PLAYER));
    }
}
