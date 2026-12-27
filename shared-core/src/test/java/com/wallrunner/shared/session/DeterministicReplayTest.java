package com.wallrunner.shared.session;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.event.GameEventBus;
import com.wallrunner.shared.snapshot.GameSnapshot;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class DeterministicReplayTest {
    private GameSimulation create(long seed) {
        GameState s = new GameState();
        s.getPlayers().put("p1", new Player("p1", "P1"));
        s.getPlayers().put("p2", new Player("p2", "P2"));
        GameSimulation sim = GameSimulation.createSeeded(s, seed, 1.0 / 120.0, true);
        sim.start();
        return sim;
    }

    private void stepScript(GameSimulation sim, int tick) {
        if ("menu".equals(sim.getSnapshot().phase()) || "gameover".equals(sim.getSnapshot().phase())) {
            sim.trySubmitInput(new GameCommand("p1", "start", tick + 1L, tick));
        }
        if (tick % 19 == 0) sim.trySubmitInput(new GameCommand("p1", "jump", 10_000L + tick, tick));
        if (tick % 29 == 0) sim.trySubmitInput(new GameCommand("p2", "jump", 20_000L + tick, tick));
        double dt = switch (tick % 17) {
            case 0 -> 0.025;
            case 3 -> 0.012;
            default -> 1.0 / 120.0;
        };
        sim.tick(dt);
    }

    @Test
    void sameSeedInputsAndTickSequenceProduceIdenticalSnapshots() {
        GameSimulation a = create(987654321L);
        GameSimulation b = create(987654321L);
        for (int i = 0; i < 1500; i++) {
            stepScript(a, i);
            stepScript(b, i);
            if (i % 100 == 0) assertEquals(a.getSnapshot(), b.getSnapshot(), "tick " + i);
        }
        assertEquals(a.getSnapshot(), b.getSnapshot());
        assertTrue(a.getSnapshot().tick() > 1000);
        a.close();
        b.close();
    }

    @Test
    void interleavedSessionsDoNotShareRandomStateEntitiesOrGlobalEvents() {
        GameEventBus global = GameEventBus.getInstance();
        global.clear();
        AtomicLong globalEvents = new AtomicLong();
        global.subscribe(com.wallrunner.shared.event.GameEvent.EventType.SCORE_CHANGE, e -> globalEvents.incrementAndGet());
        global.subscribe(com.wallrunner.shared.event.GameEvent.EventType.PLAYER_JUMP, e -> globalEvents.incrementAndGet());
        try {
            GameSimulation solo1 = create(4242L);
            GameSimulation solo2 = create(4242L);
            GameSimulation interleavedA = create(4242L);
            GameSimulation otherSession = create(7777L);
            for (int i = 0; i < 900; i++) {
                stepScript(interleavedA, i);
                stepScript(otherSession, i); // 交错推进另一个随机种子的会话
            }
            for (int i = 0; i < 900; i++) stepScript(solo1, i);

            assertEquals(solo1.getSnapshot(), interleavedA.getSnapshot(), "交错运行不得影响同种子会话结果");
            assertNotEquals(solo1.getSnapshot(), otherSession.getSnapshot());
            assertEquals(0L, globalEvents.get(), "会话事件不得泄漏到全局 GameEventBus.getInstance()");
            assertFalse(solo1.getEventBus() == interleavedA.getEventBus());
            solo1.close();
            solo2.close();
            interleavedA.close();
            otherSession.close();
        } finally {
            global.clear();
        }
    }

    @Test
    void longRunningSimulationKeepsQueuesAndSnapshotsBounded() {
        GameSimulation sim = create(55L);
        sim.start();
        assertTimeout(Duration.ofSeconds(20), () -> {
            List<GameSnapshot> retained = new ArrayList<>();
            for (int i = 0; i < 20_000; i++) {
                if (i % 200 == 0) {
                    retained.add(sim.getSnapshot());
                    if (retained.size() > 10) retained.remove(0);
                }
                if (i % 7 == 0) sim.trySubmitInput(new GameCommand("p1", "jump", i + 1, i));
                sim.tick(1.0 / 120.0);
                assertTrue(sim.getPendingCommandCount() <= GameSimulation.DEFAULT_INPUT_CAPACITY);
                assertTrue(sim.getInputAcks().size() <= 256);
            }
            for (GameSnapshot s : retained) {
                assertEquals(s, com.wallrunner.shared.snapshot.GameSnapshot.from(s.toGameState(), s.tick()));
            }
        });
        sim.close();
    }
}
