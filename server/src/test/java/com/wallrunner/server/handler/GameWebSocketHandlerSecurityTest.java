package com.wallrunner.server.handler;

import com.wallrunner.server.service.DedicatedService;
import com.wallrunner.server.service.RelayService;
import com.wallrunner.server.service.RoomManager;
import com.wallrunner.server.service.SessionManager;
import com.wallrunner.server.support.RecordingWebSocketSession;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;

import static org.junit.jupiter.api.Assertions.*;

class GameWebSocketHandlerSecurityTest {
    private SessionManager sessions;
    private RoomManager rooms;
    private DedicatedService dedicated;
    private GameWebSocketHandler handler;

    @BeforeEach
    void setUp() {
        sessions = new SessionManager();
        rooms = new RoomManager();
        dedicated = new DedicatedService(rooms, sessions, "DEDICATED-MAIN", 2, 8000, 15000);
        RelayService relay = new RelayService(rooms, sessions);
        handler = new GameWebSocketHandler(sessions, rooms, dedicated, relay);
    }

    private RecordingWebSocketSession connect(String id) {
        RecordingWebSocketSession s = new RecordingWebSocketSession(id);
        handler.afterConnectionEstablished(s);
        return s;
    }

    private void send(RecordingWebSocketSession s, String json) throws Exception {
        handler.handleTextMessage(s, new TextMessage(json));
    }

    @Test
    void duplicateClientIdCannotHijackAnotherConnectionPlayer() throws Exception {
        RecordingWebSocketSession s1 = connect("conn-alice");
        RecordingWebSocketSession s2 = connect("conn-mallory");
        send(s1, "{\"type\":\"mode_select\",\"mode\":\"dedicated\",\"name\":\"Alice\",\"clientId\":\"same-id\"}");
        send(s2, "{\"type\":\"mode_select\",\"mode\":\"dedicated\",\"name\":\"Mallory\",\"clientId\":\"same-id\"}");
        dedicated.tick();

        GameState state = rooms.getRoom("DEDICATED-MAIN");
        assertEquals("Alice", state.getPlayers().get("conn-alice").getName());
        assertEquals("Mallory", state.getPlayers().get("conn-mallory").getName());
    }

    @Test
    void inputUsesBoundConnectionIdentityNotMessagePlayerId() throws Exception {
        RecordingWebSocketSession s1 = connect("conn-victim");
        RecordingWebSocketSession s2 = connect("conn-attacker");
        send(s1, "{\"type\":\"mode_select\",\"mode\":\"dedicated\",\"name\":\"Victim\"}");
        send(s2, "{\"type\":\"mode_select\",\"mode\":\"dedicated\",\"name\":\"Attacker\"}");
        dedicated.tick();

        send(s2, "{\"type\":\"input\",\"playerId\":\"conn-victim\",\"action\":\"jump\"}");
        dedicated.tick();

        GameState state = rooms.getRoom("DEDICATED-MAIN");
        assertFalse(state.getPlayers().get("conn-victim").isJumping(), "伪造 playerId 不得让其他玩家起跳");
        assertFalse(state.getPlayers().get("conn-attacker").isJumping(), "伪造身份输入应被拒绝，而不是落到任一方");

        send(s2, "{\"type\":\"input\",\"action\":\"jump\"}");
        dedicated.tick();
        assertTrue(state.getPlayers().get("conn-attacker").isJumping(), "省略 playerId 时应使用连接绑定身份");
        assertFalse(s2.receivedOfType("error").isEmpty());
    }

    @Test
    void unboundSessionCannotSpoofDisconnectOrPongForAnotherPlayerOrRoom() throws Exception {
        RecordingWebSocketSession victim = connect("conn-victim");
        RecordingWebSocketSession attacker = connect("conn-attacker");
        send(victim, "{\"type\":\"mode_select\",\"mode\":\"dedicated\",\"name\":\"Victim\"}");
        dedicated.tick();
        Player p = rooms.getRoom("DEDICATED-MAIN").getPlayers().get("conn-victim");
        p.setPingAcknowledged(false);

        send(attacker, "{\"type\":\"disconnect\",\"playerId\":\"conn-victim\",\"roomId\":\"DEDICATED-MAIN\"}");
        send(attacker, "{\"type\":\"pong\",\"playerId\":\"conn-victim\",\"roomId\":\"DEDICATED-MAIN\"}");

        assertFalse(p.isDisconnected(), "未绑定会话不得按消息中的 playerId/roomId 标记他人离线");
        assertFalse(p.isPingAcknowledged(), "未绑定会话不得伪造他人 pong");
        assertFalse(attacker.receivedOfType("error").isEmpty(), "非法越权消息应收到错误响应");
    }

    @Test
    void unboundInputUnknownTypeWrongFieldTypeAndOversizeGetError() throws Exception {
        RecordingWebSocketSession s = connect("conn-unbound");
        send(s, "{\"type\":\"input\",\"action\":\"jump\"}");
        send(s, "{\"type\":\"no_such_type\"}");
        send(s, "{\"type\":\"input\",\"action\":123}");
        send(s, "{\"type\":\"ping\",\"data\":\"" + "x".repeat(70_000) + "\"}");

        assertEquals(4, s.receivedOfType("error").size(), "非法或超限消息应逐条返回 error 且不抛出异常");
        assertNull(sessions.getRoomId(s.getId()));
    }

    @Test
    void relayInputForwardedToHostCarriesAuthenticatedSenderId() throws Exception {
        RecordingWebSocketSession host = connect("conn-host");
        RecordingWebSocketSession guest = connect("conn-guest");
        send(host, "{\"type\":\"mode_select\",\"mode\":\"relay\",\"role\":\"create\",\"roomId\":\"ROOM1\",\"name\":\"Host\"}");
        send(guest, "{\"type\":\"mode_select\",\"mode\":\"relay\",\"role\":\"join\",\"roomId\":\"ROOM1\",\"name\":\"Guest\"}");
        host.sentMessages.clear();

        send(guest, "{\"type\":\"input\",\"action\":\"jump\",\"playerId\":\"forged-host-id\"}");
        assertTrue(host.sentMessages.isEmpty(), "伪造 playerId 的转发输入必须被拒绝");

        send(guest, "{\"type\":\"input\",\"action\":\"jump\"}");
        assertFalse(host.sentMessages.isEmpty(), "房主应收到合法访客输入");
        String forwarded = host.sentMessages.get(host.sentMessages.size() - 1);
        assertTrue(forwarded.contains("\"playerId\":\"conn-guest\""), "转发给房主的 playerId 必须为连接绑定身份: " + forwarded);
    }
}
