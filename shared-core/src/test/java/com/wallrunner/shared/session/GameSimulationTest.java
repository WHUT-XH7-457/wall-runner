package com.wallrunner.shared.session;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.snapshot.GameSnapshot;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class GameSimulationTest {
    private GameState initialState() {
        GameState s = new GameState();
        s.getPlayers().put("p1", new Player("p1", "A"));
        return s;
    }

    @Test
    void lifecycleAndWriterThreadAreEnforced() throws Exception {
        GameSimulation sim = GameSimulation.createSeeded(initialState(), 123L, 0.01, true);
        sim.tick(1.0);
        assertEquals(0, sim.getSnapshot().frames(), "start 前不得推进模拟");
        sim.start();
        sim.submitTask(world -> world.setPhase("playing"));
        sim.tick(0.025);
        assertEquals(2, sim.getSnapshot().frames(), "deltaTime 按秒换算固定步长");

        GameSimulation other = GameSimulation.createSeeded(initialState(), 123L, 0.01, true);
        other.start();
        other.tick(0.01);
        AtomicBoolean threw = new AtomicBoolean();
        Thread t = new Thread(() -> {
            try { other.tick(0.01); } catch (IllegalStateException expected) { threw.set(true); }
        });
        t.start();
        t.join(2000);
        assertTrue(threw.get(), "非模拟写线程调用 tick 必须被拒绝");
        other.close();
    }

    @Test
    void snapshotIsDeeplyImmutableAndUnaffectedByLaterTicks() {
        GameState initial = initialState();
        GameSimulation sim = GameSimulation.createSeeded(initial, 99L, 1.0 / 120.0, true);
        sim.start();
        sim.tick(0.05);
        GameSnapshot published = sim.getSnapshot();
         com.wallrunner.shared.snapshot.PlayerSnapshot snapshotPlayer = published.players().values().iterator().next();
        double publishedY = published.players().get("p1").y();

        assertThrows(UnsupportedOperationException.class, () -> published.players().put("x", snapshotPlayer));
        assertThrows(UnsupportedOperationException.class, () -> published.obstacles().clear());
        assertThrows(UnsupportedOperationException.class, () -> snapshotPlayer.effects().add("hack"));

        sim.tick(1.0); // 触发最多 5 次补偿
        sim.tick(1.0);
        assertTrue(published.tick() < sim.getSnapshot().tick());
        double firstY = publishedY;
        assertEquals(publishedY, published.players().get("p1").y(), "已发布快照不得随后续模拟改变");
        assertEquals(firstY, published.players().get("p1").y());

        initial.getPlayers().get("p1").setY(7777);
        assertNotEquals(7777, sim.getSnapshot().players().get("p1").y());

        GameState copy = published.toGameState();
        copy.getPlayers().get("p1").setY(-99999);
        assertEquals(firstY, published.players().get("p1").y());
    }

    @Test
    void inputSequenceDeduplicationAndCloseWork() {
        GameSimulation sim = GameSimulation.createSeeded(initialState(), 7L, 0.01, true);
        sim.start();
        sim.trySubmitInput(new GameCommand("p1", "jump", 1, 1));
        sim.trySubmitInput(new GameCommand("p1", "jump", 1, 2)); // 重复序列号只处理一次
        sim.tick(0.01);
        assertEquals(Map.of("p1", 1L), sim.getInputAcks());

        sim.close();
        long closedTick = sim.getSnapshot().tick();
        sim.trySubmitInput(new GameCommand("p1", "jump", 2, 3));
        sim.tick(1.0);
        assertTrue(sim.isClosed());
        assertTrue(sim.getEventBus().isClosed());
        assertEquals(closedTick, sim.getSnapshot().tick());
    }
}
