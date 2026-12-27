package com.wallrunner.client.session;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.snapshot.GameSnapshot;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class PredictionReconciliationTest {
    @Test
    void restoresAuthoritativeStateAndReplaysOnlyUnacknowledgedInputs() {
        Queue<GameCommand> sent = new ConcurrentLinkedQueue<>();
        SessionNetworkBridge bridge = new SessionNetworkBridge() {
            @Override public void sendInput(GameCommand command) { sent.add(command); }
            @Override public void sendState(GameSnapshot snapshot, Map<String, Long> inputAcks) {}
        };
        DedicatedSession session = new DedicatedSession("me", new Player("me", "Me"), bridge, true, 9L);
        session.start();

        GameState auth0 = authWithLocal(0.0, false);
        session.offerAuthoritativeState(auth0, 100, Map.of("me", 0L));
        session.tick(0.0);
        assertEquals(0.0, session.getSnapshot().players().get("me").y(), 1e-6);

        session.submitInput(new GameCommand("me", "jump", 1L, 1L));
        session.tick(0.0);
        assertEquals(1, sent.size());
        assertEquals(1L, sent.peek().sequence());
        double predictedY = session.getSnapshot().players().get("me").y();
        assertTrue(predictedY < 0 && session.getSnapshot().players().get("me").jumping());
        assertEquals(1, session.getPendingInputHistorySize());

        // 服务端尚未确认 seq=1 的快照：恢复权威基准后重放未确认输入
        GameState auth1 = authWithLocal(0.0, false);
        session.offerAuthoritativeState(auth1, 101, Map.of("me", 0L));
        session.tick(0.0);
        assertEquals(predictedY, session.getSnapshot().players().get("me").y(), 1e-6);
        assertEquals(1, session.getPendingInputHistorySize());

        // 乱序与重复快照忽略
        GameState stale = authWithLocal(555.0, false);
        session.offerAuthoritativeState(stale, 100, Map.of("me", 0L));
        session.tick(0.0);
        assertEquals(101L, session.getSnapshot().tick());
        assertNotEquals(555.0, session.getSnapshot().players().get("me").x());

        // 服务端已处理 seq=1 的权威快照：确认后不再重放
        GameState auth2 = authWithLocal(-10.0, true);
        session.offerAuthoritativeState(auth2, 102, Map.of("me", 1L));
        session.tick(0.0);
        assertEquals(0, session.getPendingInputHistorySize());
        assertEquals(-10.0, session.getSnapshot().players().get("me").y(), 1e-6);

        // 输入状态从未被客户端反向修改
        assertEquals(0.0, auth0.getPlayers().get("me").getY(), 1e-6);
        session.close();
    }

    @Test
    void interpolatesRemotePlayersAndBoundsHistoryOnReconnect() {
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        RelayGuestSession guest = new RelayGuestSession("me", new Player("me", "Me"),
                SessionNetworkBridge.noop(), () -> false, clock::get, 3L);
        guest.start();

        GameState s0 = new GameState();
        s0.setPhase("playing");
        Player remote0 = new Player("remote", "R");
        remote0.setX(0); remote0.setY(0);
        s0.getPlayers().put("remote", remote0);
        s0.getPlayers().put("me", new Player("me", "Me"));
        guest.offerAuthoritativeState(s0, 1, Map.of());
        guest.tick(0.0);

        clock.set(1_100_000_000L);
        GameState s1 = new GameState();
        s1.setPhase("playing");
        Player remote1 = new Player("remote", "R");
        remote1.setX(20); remote1.setY(0);
        s1.getPlayers().put("remote", remote1);
        s1.getPlayers().put("me", new Player("me", "Me"));
        guest.offerAuthoritativeState(s1, 2, Map.of());
        guest.tick(0.0);

        // renderTime - delay(50ms) = 1.05s，正好位于 t0=1.0s 与 t1=1.1s 的中点
        clock.set(1_100_000_000L);
        guest.tick(0.0);
        assertEquals(10.0, guest.getSnapshot().players().get("remote").x(), 0.01);

        for (long tick = 10; tick < 80; tick++) {
            clock.addAndGet(1_000_000L);
            GameState s = new GameState();
            s.getPlayers().put("me", new Player("me", "Me"));
            guest.offerAuthoritativeState(s, tick, Map.of());
        }
        guest.tick(0.0);
        assertTrue(guest.getInterpolatorHistorySize() <= 30, "插值历史缓存不得超过上限");

        guest.resetAuthoritativeHistory();
        GameState afterReconnect = new GameState();
        Player p = new Player("me", "Me");
        p.setX(42);
        afterReconnect.getPlayers().put("me", p);
        guest.offerAuthoritativeState(afterReconnect, 1, Map.of()); // 新周期 tick 从 1 重新开始
        guest.tick(0.0);
        assertEquals(42.0, guest.getSnapshot().players().get("me").x(), 1e-6, "重连重置后应接受新 tick 序列");
        guest.close();
    }

    private GameState authWithLocal(double y, boolean jumping) {
        GameState s = new GameState();
        s.setPhase("playing");
        s.setFrames(10);
        Player p = new Player("me", "Me");
        p.setX(60); p.setY(y); p.setJumping(jumping);
        s.getPlayers().put("me", p);
        return s;
    }
}
