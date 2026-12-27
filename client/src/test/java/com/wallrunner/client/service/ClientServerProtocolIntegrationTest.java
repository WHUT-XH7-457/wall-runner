package com.wallrunner.client.service;

import com.wallrunner.server.service.RoomManager;
import com.wallrunner.server.service.DedicatedService;
import com.wallrunner.server.service.SessionManager;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.snapshot.GameSnapshot;
import org.junit.jupiter.api.*;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class ClientServerProtocolIntegrationTest {

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableWebSocket
    @org.springframework.scheduling.annotation.EnableScheduling
    @ComponentScan(basePackages = {"com.wallrunner.server.service", "com.wallrunner.server.handler", "com.wallrunner.server.config"})
    static class TestServerApp {

    }

    private static ConfigurableApplicationContext server;
    private static int port;
    private final List<WebSocketClientService> clients = new ArrayList<>();

    @BeforeAll
    static void startServer() {
        server = new SpringApplicationBuilder(TestServerApp.class)
                .web(WebApplicationType.SERVLET)
                .run("--server.port=0", "--server.address=127.0.0.1",
                        "--dedicated.tick-ms=8", "--dedicated.broadcast-every-ticks=2",
                        "--logging.level.root=WARN");
        port = server.getEnvironment().getProperty("local.server.port", Integer.class);
        assertNotNull(port);
        assertTrue(port > 0);
    }

    @AfterAll
    static void stopServer() {
        if (server != null) server.close();
    }

    @AfterEach
    void closeClients() {
        for (WebSocketClientService c : clients) c.disconnect();
    }

    private WebSocketClientService client() {
        WebSocketClientService c = new WebSocketClientService("玩家", true, true, true, true,
                5.0, 10, 0.6, "127.0.0.1", port);
        clients.add(c);
        assertTrue(c.connect(c.getServerUrl()));
        return c;
    }

    private static void await(BooleanSupplier condition, Duration timeout, String message) throws Exception {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) return;
            Thread.sleep(15);
        }
        assertTrue(condition.getAsBoolean(), message + " (timeout)");
    }

    private static String findType(Queue<Map<String, Object>> messages, String type) {
        for (Map<String, Object> m : messages) {
            if (type.equals(m.get("type"))) return (String) m.get("type");
        }
        return null;
    }

    @Test
    void dedicatedRealWebSocketJoinJumpAndIdentitySpoofRejection() throws Exception {
        WebSocketClientService alice = client();
        WebSocketClientService bob = client();
        Queue<Map<String, Object>> aliceMsgs = new ConcurrentLinkedQueue<>();
        Queue<WebSocketClientService.StateEnvelope> aliceStates = new ConcurrentLinkedQueue<>();
        Queue<WebSocketClientService.StateEnvelope> bobStates = new ConcurrentLinkedQueue<>();
        alice.setOnMessage(aliceMsgs::add);
        alice.setOnStateEnvelope(aliceStates::add);
        bob.setOnStateEnvelope(bobStates::add);

        alice.joinDedicated("Alice");
        await(() -> alice.getMyId() != null,
                Duration.ofSeconds(3), "alice mode_confirmed");
        assertNotEquals(alice.getClientId(), alice.getMyId(), "网络 playerId 绑定为服务端连接身份");
        assertEquals("DEDICATED-MAIN", alice.getCurrentRoomId());

        bob.joinDedicated("Bob");
        await(() -> bob.getMyId() != null, Duration.ofSeconds(3), "bob mode_confirmed");
        assertNotEquals(alice.getMyId(), bob.getMyId());
        await(() -> aliceStates.stream().anyMatch(e -> e.state().getPlayers().size() >= 2),
                Duration.ofSeconds(3), "alice sees both players");

        aliceStates.clear();
        bobStates.clear();
        String aliceIdForAck = alice.getMyId();
        alice.sendInput("jump", 7L);
        String aliceId = alice.getMyId();
        await(() -> aliceStates.stream().anyMatch(e -> {
            var p = e.state().getPlayers().get(aliceId);
            return p != null && p.isJumping();
        }), Duration.ofSeconds(3), "server-authoritative jump state broadcast");
        await(() -> aliceStates.stream().anyMatch(e -> e.inputAcks().get(aliceIdForAck) != null
                && e.inputAcks().get(aliceIdForAck).longValue() == 7L), Duration.ofSeconds(3), "server inputAcks reaches client");
        assertTrue(bobStates.stream().noneMatch(e -> {
            var b = e.state().getPlayers().get(bob.getMyId());
            return b != null && b.isJumping();
        }), "未发送跳跃的 Bob 不应因 Alice 输入而起跳");

        // 伪造 Bob 身份输入：客户端仍按 Map 契约允许组包，服务端必须拒绝并回 error
        alice.send(Map.of("type", "input", "action", "pause", "playerId", bob.getMyId()));
        await(() -> findType(aliceMsgs, "error") != null, Duration.ofSeconds(3), "spoof error response");

        alice.disconnect();
        assertTrue(awaitDisconnected(alice));
        bob.disconnect();
    }

    private static boolean awaitDisconnected(WebSocketClientService c) {
        try {
            await(() -> !c.isConnected(), Duration.ofSeconds(2), "client disconnected");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Test
    void relayHostGuestEndToEndStateAckInputAndRoomCleanup() throws Exception {
        WebSocketClientService host = client();
        WebSocketClientService guest = client();
        Queue<Map<String, Object>> hostMsgs = new ConcurrentLinkedQueue<>();
        Queue<Map<String, Object>> guestMsgs = new ConcurrentLinkedQueue<>();
        Queue<WebSocketClientService.StateEnvelope> guestStates = new ConcurrentLinkedQueue<>();
        Queue<WebSocketClientService.StateEnvelope> hostStates = new ConcurrentLinkedQueue<>();
        host.setOnMessage(hostMsgs::add);
        host.setOnStateEnvelope(hostStates::add);
        guest.setOnMessage(guestMsgs::add);
        guest.setOnStateEnvelope(guestStates::add);

        host.createRoom("Host", "INT01");
        await(() -> host.getCurrentRoomId() != null && host.getMyId() != null, Duration.ofSeconds(3), "room created");
        assertEquals("INT01", host.getCurrentRoomId());
        RoomManager rooms = server.getBean(RoomManager.class);
        assertTrue(rooms.isRoomExists("INT01"));

        guest.joinRoom("INT01", "Guest");
        await(() -> guest.getMyId() != null && guest.getCurrentRoomId() != null, Duration.ofSeconds(3), "guest joined");
        await(() -> hostMsgs.stream().anyMatch(m -> "player_joined".equals(m.get("type"))
                && guest.getMyId().equals(m.get("playerId"))), Duration.ofSeconds(3), "host sees canonical guest id");

        // 访客输入经服务端中继给房主，身份由服务端绑定
        hostMsgs.clear();
        guest.sendInput("jump", 9L);
        await(() -> hostMsgs.stream().anyMatch(m -> "input".equals(m.get("type"))
                && guest.getMyId().equals(m.get("playerId")) && m.get("sequence") instanceof Number n && n.longValue() == 9L),
                Duration.ofSeconds(3), "host receives canonical guest input with sequence");

        // 房主发布带 tick 和 inputAcks 的 StateMessage，访客通过强类型回调收到
        GameSnapshot state = GameSnapshot.from(new GameState(), 123L);
        host.sendState(state, Map.of(guest.getMyId(), 9L));
        await(() -> guestStates.stream().anyMatch(e -> e.tick() == 123L
                && Long.valueOf(9L).equals(e.inputAcks().get(guest.getMyId()))),
                Duration.ofSeconds(3), "guest receives typed state tick and acks");

        // 访客伪造 state 发布被拒绝且不发给房主
        hostStates.clear();
        guest.send(Map.of("type", "state", "payload", "{\"players\":{},\"phase\":\"playing\"}", "tick", 999L));
        await(() -> guestMsgs.stream().anyMatch(m -> "error".equals(m.get("type"))), Duration.ofSeconds(3), "guest state forbidden");
        Thread.sleep(80);
        assertTrue(hostStates.isEmpty(), "非房主发送的 state 不得转发给房主或其他访客");

        // 房主退出后房间销毁、访客收到 room_closed 且绑定清理
        host.disconnect();
        await(() -> guestMsgs.stream().anyMatch(m -> "room_closed".equals(m.get("type"))),
                Duration.ofSeconds(3), "guest receives room_closed");
        await(() -> !rooms.isRoomExists("INT01"), Duration.ofSeconds(3), "relay room removed");
        SessionManager sm = server.getBean(SessionManager.class);
        assertNull(sm.getRoomId(guest.getMyId()), "访客房间绑定已清理但底层 WS 会话仍保持在线");
        guest.disconnect();
    }

    @Test
    void abruptDisconnectResumesSamePlayerRotatesTokenAndRejectsReplay() throws Exception {
        WebSocketClientService a = client();
        WebSocketClientService thief = client();
        Queue<Map<String, Object>> aMsgs = new ConcurrentLinkedQueue<>();
        Queue<Map<String, Object>> thiefMsgs = new ConcurrentLinkedQueue<>();
        a.setOnMessage(aMsgs::add);
        thief.setOnMessage(thiefMsgs::add);

        a.joinDedicated("ReconnectName");
        await(() -> a.getMyId() != null && aMsgs.stream().anyMatch(m -> "mode_confirmed".equals(m.get("type"))),
                Duration.ofSeconds(3), "initial dedicated confirmation");
        Map<String, Object> firstConfirm = aMsgs.stream().filter(m -> "mode_confirmed".equals(m.get("type")))
                .reduce((x, y) -> y).orElseThrow();
        String oldPlayerId = a.getMyId();
        String oldToken = (String) firstConfirm.get("resumeToken");
        assertNotNull(oldToken);

        DedicatedService ds = server.getBean(DedicatedService.class);
        SessionManager sm = server.getBean(SessionManager.class);
        int playersBefore = ds.getSnapshot("DEDICATED-MAIN").players().size();

        // 异常/直接 socket 断开（非 sendDisconnect 主动退出）保留重连凭证
        a.disconnect();
        await(() -> sm.getSession(oldPlayerId) == null, Duration.ofSeconds(3), "old server session unregistered");
        await(() -> ds.getSnapshot("DEDICATED-MAIN").players().get(oldPlayerId) != null
                && ds.getSnapshot("DEDICATED-MAIN").players().get(oldPlayerId).disconnected(),
                Duration.ofSeconds(3), "player marked disconnected by simulation tick");

        assertTrue(a.connect(a.getServerUrl()), "transport reconnect");
        aMsgs.clear();
        a.joinDedicated("ReconnectNameResumed");
        await(() -> a.getMyId() != null && aMsgs.stream().anyMatch(m -> "mode_confirmed".equals(m.get("type"))),
                Duration.ofSeconds(3), "resume confirmation");
        assertEquals(oldPlayerId, a.getMyId(), "重连恢复同一玩家身份");
        String newToken = (String) aMsgs.stream().filter(m -> "mode_confirmed".equals(m.get("type")))
                .reduce((x, y) -> y).orElseThrow().get("resumeToken");
        assertNotNull(newToken);
        assertNotEquals(oldToken, newToken, "重连后轮换 token");
        assertEquals(playersBefore, ds.getSnapshot("DEDICATED-MAIN").players().size(),
                "重连复用原玩家实体，不新增重复玩家");

        // 伪造 token 与已轮换旧 token 均拒绝
        thief.send(Map.of("type", "mode_select", "mode", "dedicated", "name", "Thief",
                "resumePlayerId", oldPlayerId, "resumeToken", "forged-token-value"));
        await(() -> thiefMsgs.stream().anyMatch(m -> "error".equals(m.get("type"))), Duration.ofSeconds(3), "forged token rejected");
        int errorsAfterForged = (int) thiefMsgs.stream().filter(m -> "error".equals(m.get("type"))).count();
        thief.send(Map.of("type", "mode_select", "mode", "dedicated", "name", "Thief2",
                "resumePlayerId", oldPlayerId, "resumeToken", oldToken));
        await(() -> thiefMsgs.stream().filter(m -> "error".equals(m.get("type"))).count() > errorsAfterForged,
                Duration.ofSeconds(3), "rotated old token rejected");
        assertNull(thief.getMyId());
    }
}
