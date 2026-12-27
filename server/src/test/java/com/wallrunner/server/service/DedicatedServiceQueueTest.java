package com.wallrunner.server.service;

import com.wallrunner.server.support.RecordingWebSocketSession;
import com.wallrunner.shared.entity.Player;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DedicatedServiceQueueTest {
    @Test
    void handleInputEnqueuesInsteadOfMutatingSimulationImmediately() {
        RoomManager rooms = new RoomManager();
        SessionManager sessions = new SessionManager();
        DedicatedService service = new DedicatedService(rooms, sessions, "DEDICATED-MAIN", 2, 8000, 15000);
        service.getOrCreateRoom();
        RecordingWebSocketSession session = new RecordingWebSocketSession("p-queue");
        Player player = new Player("p-queue", "Queue");
        service.join("DEDICATED-MAIN", player, session);
        service.tick();
        service.handleInput("DEDICATED-MAIN", "p-queue", "jump");
        assertFalse(service.getGameState().getPlayers().get("p-queue").isJumping(),
                "网络线程调用 handleInput 只入队，不能直接修改实体");

        service.tick();
        assertTrue(service.getGameState().getPlayers().get("p-queue").isJumping(), "下一次模拟 tick 应消费输入");
    }

    @Test
    void overflowingInputQueueDoesNotBlockOrCorruptState() throws Exception {
        RoomManager rooms = new RoomManager();
        SessionManager sessions = new SessionManager();
        DedicatedService service = new DedicatedService(rooms, sessions, "DEDICATED-MAIN", 2, 8000, 15000);
        service.getOrCreateRoom();
        Player player = new Player("p-overflow", "Overflow");
        service.join("DEDICATED-MAIN", player, new RecordingWebSocketSession("p-overflow"));

        Thread t = new Thread(() -> {
            for (int i = 0; i < 2000; i++) {
                service.handleInput("DEDICATED-MAIN", "p-overflow", "jump");
            }
        });
        t.start();
        t.join(2000);
        assertFalse(t.isAlive(), "队列满时网络线程不得阻塞");
        assertDoesNotThrow(service::tick);
        assertEquals(1, rooms.getRoom("DEDICATED-MAIN").getFrames(), "一次 tick 只推进一帧");
    }
}
