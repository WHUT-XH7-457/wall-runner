package com.wallrunner.server.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wallrunner.server.support.RecordingWebSocketSession;
import com.wallrunner.shared.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DedicatedRoomLifecycleTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void joinAndInputAreAppliedOnlyOnTickAndAcksBroadcast() throws Exception {
        RoomManager roomManager = new RoomManager();
        SessionManager sessions = new SessionManager();
        DedicatedService service = new DedicatedService(roomManager, sessions, "DEDICATED-MAIN", 1, 8000, 15000);
        RecordingWebSocketSession session = new RecordingWebSocketSession("player-ack");
        handlerRegister(session, sessions);
        service.getOrCreateRoom();
        service.join("DEDICATED-MAIN", new Player("player-ack", "Ack"), session);

        assertTrue(service.isRoomMember("DEDICATED-MAIN", "player-ack"));
        assertEquals(0, service.getSnapshot("DEDICATED-MAIN").players().size(),
                "join 尚未在模拟 tick 执行前，成员元数据就绪但世界实体未在调用线程生成");
        service.handleInput("DEDICATED-MAIN", "player-ack", "jump", 42L);
        assertTrue(service.getSnapshot("DEDICATED-MAIN").players().isEmpty());

        service.tickOnce(System.currentTimeMillis());
        assertTrue(service.getSnapshot("DEDICATED-MAIN").players().get("player-ack").jumping());
        assertEquals(Long.valueOf(42L), service.getDedicatedRoom("DEDICATED-MAIN")
                .getSimulation().getInputAcks().get("player-ack"));

        // 找到含 inputAcks 的 state 广播，验证线上 JSON 包含确认表
        Map<?, ?> stateMsg = mapper.readValue(session.lastMessage(), Map.class);
        assertEquals("state", stateMsg.get("type"));
        Map<?, ?> acks = (Map<?, ?>) stateMsg.get("inputAcks");
        assertNotNull(acks);
        assertEquals(42, ((Number) acks.get("player-ack")).intValue());
        service.close();
    }

    @Test
    void duplicateSequenceIsIgnoredAndCopiesAreDetached() {
        RoomManager roomManager = new RoomManager();
        SessionManager sessions = new SessionManager();
        DedicatedService service = new DedicatedService(roomManager, sessions, "DEDICATED-MAIN", 1, 8000, 15000);
        service.getOrCreateRoom();
        service.join("DEDICATED-MAIN", new Player("p1", "P1"), new RecordingWebSocketSession("p1"));
        service.tickOnce(1_000_000L);

        service.handleInput("DEDICATED-MAIN", "p1", "pause", 10L);
        service.tickOnce(1_000_008L);
        assertTrue(service.getSnapshot("DEDICATED-MAIN").players().get("p1").paused());

        service.handleInput("DEDICATED-MAIN", "p1", "resume", 10L); // 重复序号忽略
        service.tickOnce(1_000_016L);
        assertTrue(service.getSnapshot("DEDICATED-MAIN").players().get("p1").paused(), "相同序列号输入不得重复执行");

        service.handleInput("DEDICATED-MAIN", "p1", "resume", 11L);
        service.tickOnce(1_000_024L);
        assertFalse(service.getSnapshot("DEDICATED-MAIN").players().get("p1").paused());

        var mutableCopy = service.getGameState();
        mutableCopy.getPlayers().get("p1").setScore(999999);
        mutableCopy.getPlayers().clear();
        assertFalse(service.getGameState().getPlayers().isEmpty());
        assertNotEquals(999999, service.getGameState().getPlayers().get("p1").getScore());
        service.close();
    }

    @Test
    void offlineRetentionAndCloseReleaseResourcesAndStopTicks() {
        RoomManager roomManager = new RoomManager();
        SessionManager sessions = new SessionManager();
        DedicatedService service = new DedicatedService(roomManager, sessions, "DEDICATED-MAIN", 2, 100, 200, 8L, 64);
        service.getOrCreateRoom();
        service.join("DEDICATED-MAIN", new Player("offline-p", "Off"), new RecordingWebSocketSession("offline-p"));
        service.tickOnce(1_000_000L);

        DedicatedRoom room = service.getDedicatedRoom("DEDICATED-MAIN");
        long now = 5_000_000L;
        room.getSimulation().submitTask(world -> {
            Player p = world.getPlayers().get("offline-p");
            p.setDisconnected(true);
            p.setOfflineTime(now - DedicatedRoom.OFFLINE_ENTITY_RETENTION_MS - 10);
        });
        service.tickOnce(now);
        assertFalse(service.getSnapshot("DEDICATED-MAIN").players().containsKey("offline-p"), "过期离线实体应被回收");
        assertFalse(service.isRoomMember("DEDICATED-MAIN", "offline-p"));

        long ticksBeforeClose = service.getRunner().getCompletedTicks();
        service.close();
        service.close();
        service.tickOnce(now + 10_000);
        assertEquals(ticksBeforeClose, service.getRunner().getCompletedTicks(), "close 后不得再推进模拟");
        assertFalse(service.getRunner().isRunning());
        assertTrue(room.getSimulation().isClosed());
        assertTrue(room.getSimulation().getEventBus().isClosed());
    }

    private void handlerRegister(RecordingWebSocketSession session, SessionManager sm) {
        sm.register(session);
    }
}
