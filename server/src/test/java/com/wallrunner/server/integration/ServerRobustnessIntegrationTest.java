package com.wallrunner.server.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wallrunner.server.service.RoomManager;
import com.wallrunner.server.service.SessionManager;
import org.junit.jupiter.api.*;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.socket.config.annotation.EnableWebSocket;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class ServerRobustnessIntegrationTest {

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableWebSocket
    @EnableScheduling
    @ComponentScan(basePackages = {"com.wallrunner.server.service", "com.wallrunner.server.handler", "com.wallrunner.server.config"})
    static class ServerApp {}

    private static ConfigurableApplicationContext server;
    private static String wsUrl;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<RawClient> opened = new java.util.ArrayList<>();
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeAll
    static void startServer() {
        server = new SpringApplicationBuilder(ServerApp.class).web(WebApplicationType.SERVLET)
                .run("--server.port=0", "--server.address=127.0.0.1", "--dedicated.tick-ms=8",
                        "--logging.level.root=WARN");
        wsUrl = "ws://127.0.0.1:" + server.getEnvironment().getProperty("local.server.port", Integer.class) + "/ws/game";
    }

    @AfterAll
    static void stopServer() { if (server != null) server.close(); }

    @AfterEach
    void closeRawClients() throws Exception {
        for (RawClient c : opened) c.closeQuietly();
        await(() -> server.getBean(SessionManager.class).getBindingStats().sessions() == 0,
                Duration.ofSeconds(5), "all sessions cleaned after test");
    }

    private RawClient rawClient() {
        RawClient c = new RawClient(httpClient, wsUrl);
        opened.add(c);
        return c;
    }

    private static void await(BooleanSupplier cond, Duration timeout, String msg) throws Exception {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (cond.getAsBoolean()) return;
            Thread.sleep(15);
        }
        assertTrue(cond.getAsBoolean(), msg);
    }

    @Test
    void malformedMessagesReturnErrorsWithoutKillingSocketAndOversizeIsBounded() throws Exception {
        RawClient c = rawClient();
        List<String> badMessages = List.of(
                "this is not json",
                "[1,2,3]",
                "{\"type\":\"input\",\"action\":{\"nested\":true}}",
                "{\"type\":\"definitely_unknown_type\"}",
                "{\"type\":\"input\",\"action\":42}"
        );
        for (String bad : badMessages) c.send(bad);
        await(() -> c.received.stream().filter(s -> s.contains("\"type\":\"error\"")).count() >= badMessages.size(),
                Duration.ofSeconds(4), "every malformed message receives typed error response");
        assertTrue(c.isOpen(), "普通非法消息按错误响应策略不踢掉连接");

        // 同一连接继续合法加入 Dedicated
        c.send("{\"type\":\"mode_select\",\"mode\":\"dedicated\",\"name\":\"StillAlive\"}");
        await(() -> c.received.stream().anyMatch(s -> s.contains("\"type\":\"mode_confirmed\"")),
                Duration.ofSeconds(4), "socket remains usable after malformed messages");

        // 超 64KB 文本帧：要么被容器/编解码器回 error，要么容器以超限关闭策略断开；服务器本身保持健康
        RawClient oversize = rawClient();
        oversize.send("{\"type\":\"ping\",\"pad\":\"" + "x".repeat(70_000) + "\"}");
        await(() -> !oversize.isOpen() || oversize.received.stream().anyMatch(s -> s.contains("\"type\":\"error\"")),
                Duration.ofSeconds(4), "oversize frame receives error or size-limit close policy");
        System.out.println("[ROBUSTNESS] oversize handled by " + (oversize.isOpen() ? "error response" : "websocket close policy"));

        RawClient fresh = rawClient();
        fresh.send("{\"type\":\"ping\"}");
        await(() -> fresh.received.stream().anyMatch(s -> s.contains("\"type\":\"pong\"")),
                Duration.ofSeconds(3), "server healthy after oversize attempt");
    }

    @Test
    void relayRoomWithMultipleGuestsReclaimsBindingsAndRoomOnExit() throws Exception {
        SessionManager sm = server.getBean(SessionManager.class);
        RoomManager rm = server.getBean(RoomManager.class);
        int baselineSessions = sm.getBindingStats().sessions();

        RawClient host = rawClient();
        host.send("{\"type\":\"mode_select\",\"mode\":\"relay\",\"role\":\"create\",\"roomId\":\"MUL9\",\"name\":\"Host\"}");
        await(() -> host.received.stream().anyMatch(s -> s.contains("\"type\":\"room_created\"")), Duration.ofSeconds(3), "room created");

        RawClient g1 = rawClient();
        RawClient g2 = rawClient();
        g1.send("{\"type\":\"mode_select\",\"mode\":\"relay\",\"role\":\"join\",\"roomId\":\"MUL9\",\"name\":\"G1\"}");
        g2.send("{\"type\":\"mode_select\",\"mode\":\"relay\",\"role\":\"join\",\"roomId\":\"MUL9\",\"name\":\"G2\"}");
        await(() -> g1.received.stream().anyMatch(s -> s.contains("\"type\":\"joined_room\""))
                && g2.received.stream().anyMatch(s -> s.contains("\"type\":\"joined_room\"")), Duration.ofSeconds(3), "both guests joined");
        assertEquals(3, sm.getAllSessions().values().stream().filter(s -> "MUL9".equals(sm.getRoomId(s.getId()))).count());

        // 非房主退出：房间保留，访客会话绑定清理
        g1.closeQuietly();
        await(() -> sm.getAllSessions().values().stream().filter(s -> "MUL9".equals(sm.getRoomId(s.getId()))).count() == 2,
                Duration.ofSeconds(3), "g1 room binding removed");
        assertTrue(rm.isRoomExists("MUL9"));

        // 房主退出：房间销毁，剩余访客收到 room_closed 且房间绑定全部清理
        host.closeQuietly();
        await(() -> !rm.isRoomExists("MUL9"), Duration.ofSeconds(3), "relay room removed when host leaves");
        await(() -> sm.getAllSessions().values().stream().noneMatch(s -> "MUL9".equals(sm.getRoomId(s.getId()))),
                Duration.ofSeconds(3), "no session remains bound to closed room");
        await(() -> g2.received.stream().anyMatch(s -> s.contains("\"type\":\"room_closed\"")),
                Duration.ofSeconds(3), "remaining guest notified room_closed");
        g2.closeQuietly();
        await(() -> sm.getBindingStats().sessions() == baselineSessions, Duration.ofSeconds(3), "session count back to baseline");
    }

    private static class RawClient {
        private final WebSocket ws;
        final Queue<String> received = new ConcurrentLinkedQueue<>();
        volatile boolean closed;
        final StringBuilder partial = new StringBuilder();

        RawClient(HttpClient client, String url) {
            this.ws = client.newWebSocketBuilder().buildAsync(URI.create(url), new WebSocket.Listener() {
                @Override public void onOpen(WebSocket webSocket) { webSocket.request(1); }
                @Override public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                    partial.append(data);
                    if (last) { received.add(partial.toString()); partial.setLength(0); }
                    webSocket.request(1);
                    return null;
                }
                @Override public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                    closed = true;
                    return null;
                }
                @Override public void onError(WebSocket webSocket, Throwable error) { closed = true; }
            }).join();
        }

        void send(String text) { ws.sendText(text, true).join(); }
        boolean isOpen() { return !closed && !ws.isOutputClosed(); }
        void closeQuietly() {
            if (closed) return;
            try { ws.sendClose(WebSocket.NORMAL_CLOSURE, "done").join(); } catch (Exception ignored) {}
            closed = true;
        }
    }
}
