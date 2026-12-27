package com.wallrunner.client.session;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.snapshot.GameSnapshot;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class GameSessionModesTest {
    @Test
    void allFourModesStartAndCloseWithoutResidualWork() {
        for (SessionMode mode : SessionMode.values()) {
            for (int round = 0; round < 5; round++) {
                ClientGameSession session = GameSessionFactory.createDetached(mode, "me",
                        new Player("me", "Tester"), SessionNetworkBridge.noop(), true);
                assertEquals(SessionStatus.CREATED, session.getStatus());
                session.start();
                assertEquals(SessionStatus.RUNNING, session.getStatus());
                session.tick(0.05);
                long tickBeforeClose = session.getSnapshot().tick();
                session.submitInput(session.createCommand("jump"));
                session.close();
                session.close();
                assertEquals(SessionStatus.CLOSED, session.getStatus());
                session.submitInput(session.createCommand("jump"));
                session.tick(1.0);
                assertEquals(tickBeforeClose, session.getSnapshot().tick(), "关闭后不得继续 tick 或接受输入");
            }
        }
    }

    @Test
    void nonAuthoritativeModesDoNotAdvanceAuthoritativeWorld() {
        for (SessionMode mode : new SessionMode[]{SessionMode.DEDICATED, SessionMode.RELAY_GUEST}) {
            AtomicLong clock = new AtomicLong(1_000_000L);
            ClientGameSession guest = mode == SessionMode.DEDICATED
                    ? new DedicatedSession("me", new Player("me", "Me"), SessionNetworkBridge.noop(), () -> true, clock::get, 5L)
                    : new RelayGuestSession("me", new Player("me", "Me"), SessionNetworkBridge.noop(), () -> true, clock::get, 5L);
            guest.start();
            GameState authoritative = new GameState();
            Player me = new Player("me", "Me");
            me.setY(-100);
            authoritative.getPlayers().put("me", me);
            Player remote = new Player("other", "Other");
            remote.setY(-200);
            authoritative.getPlayers().put("other", remote);
            authoritative.setPhase("playing");
            authoritative.setFrames(50);
            com.wallrunner.shared.entity.Obstacle obs = new com.wallrunner.shared.entity.Obstacle();
            obs.setX(80); obs.setY(-500); obs.setType("floating");
            authoritative.getObstacles().add(obs);

            guest.offerAuthoritativeState(authoritative, 10, Map.of("me", 0L));
            guest.tick(1.0 / 120.0);
            GameSnapshot afterSync = guest.getSnapshot();
            assertEquals(50, afterSync.frames());
            double obstacleY = afterSync.obstacles().get(0).y();

            for (int i = 0; i < 30; i++) guest.tick(1.0 / 120.0);
            assertEquals(50, guest.getSnapshot().frames(), "非权威客户端 tick 不得推进权威帧号");
            assertEquals(obstacleY, guest.getSnapshot().obstacles().get(0).y(), 1e-9);
            assertEquals(-100, guest.getSnapshot().players().get("me").y(), 1e-9, "无输入时不得自行推进本地世界");
            assertEquals(-500, obs.getY(), "客户端输入/模拟不得反向修改传入的权威实体");
            guest.close();
        }
    }

    @Test
    void fixedDeltaAndBacklogCapAreBounded() {
        SinglePlayerSession single = new SinglePlayerSession("me", new Player("me", "Me"), 1234L);
        single.start();
        single.submitInput(single.createCommand("start"));
        single.tick(0.0);
        assertEquals(0, single.getSnapshot().frames());
        single.tick(4.0 / 120.0); // 4 个固定步（低于单帧补偿上限 5）
        assertEquals(4, single.getSnapshot().frames());
        single.tick(10.0); // 大卡顿最多补偿 5 步
        assertEquals(9, single.getSnapshot().frames());

        single.submitInput(single.createCommand("pause"));
        single.tick(1.0 / 120.0);
        assertEquals(SessionStatus.PAUSED, single.getStatus());
        int pausedFrames = single.getSnapshot().frames();
        single.tick(1.0);
        assertEquals(pausedFrames, single.getSnapshot().frames());
        single.submitInput(single.createCommand("resume"));
        single.tick(1.0 / 120.0);
        assertEquals(SessionStatus.RUNNING, single.getStatus());
    }

    @Test
    void hostConsumesGuestInputOnSimulationTickAndAcknowledgesSequence() {
        ConcurrentLinkedQueue<GameSnapshot> sent = new ConcurrentLinkedQueue<>();
        SessionNetworkBridge bridge = new SessionNetworkBridge() {
            @Override public void sendInput(GameCommand command) { fail("房主本地输入不应发送给服务器"); }
            @Override public void sendState(GameSnapshot snapshot, Map<String, Long> inputAcks) {
                sent.add(snapshot);
            }
        };
        RelayHostSession host = new RelayHostSession("host", new Player("host", "Host"), 77L, 5.0, 10, bridge);
        host.start();
        Player guest = new Player("guest", "Guest");
        host.offerPlayerJoined(guest);
        host.submitInput(host.createCommand("start"));
        host.tick(1.0 / 120.0);
        assertTrue(host.getSnapshot().players().containsKey("guest"));

        Thread networkThread = new Thread(() -> host.offerRelayInput(new GameCommand("guest", "jump", 5, 100L)));
        networkThread.start();
        try { networkThread.join(); } catch (InterruptedException e) { fail(e); }
        host.tick(1.0 / 120.0);
        assertTrue(host.getSnapshot().players().get("guest").jumping(), "房主模拟消费访客跳跃输入");
        assertFalse(sent.isEmpty());
        assertEquals("relay_host", host.getMode().rendererKey());
        host.close();
    }

    @Test
    void localPlayerIdentityRebindsCleanlyOnModeConfirmation() {
        DedicatedSession session = new DedicatedSession("temp-client-id", new Player("temp-client-id", "Me"),
                SessionNetworkBridge.noop(), true, 5L);
        session.start();
        session.confirmPlayerId("conn-123");
        session.tick(0.0);
        assertEquals("conn-123", session.getLocalPlayerId());
        assertTrue(session.getSnapshot().players().containsKey("conn-123"));
        assertFalse(session.getSnapshot().players().containsKey("temp-client-id"));
        session.close();
    }
}
