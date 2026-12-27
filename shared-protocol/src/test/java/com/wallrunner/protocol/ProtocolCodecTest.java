package com.wallrunner.protocol;

import com.wallrunner.protocol.message.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ProtocolCodecTest {
    private final ProtocolCodec codec = new ProtocolCodec();

    @TestFactory
    List<DynamicTest> legacyFixturesRoundTrip() throws Exception {
        String[] names = {
            "mode-select-dedicated.json", "mode-select-relay-join.json", "input-legacy.json",
            "state-string-payload.json", "ping.json", "pong.json", "disconnect.json",
            "room-created-legacy.json", "mode-confirmed.json", "player-joined.json", "error.json"
        };
        List<DynamicTest> tests = new ArrayList<>();
        for (String name : names) {
            tests.add(DynamicTest.dynamicTest(name, () -> {
                String json = new String(getClass().getResourceAsStream("/fixtures/" + name).readAllBytes(),
                        StandardCharsets.UTF_8);
                ProtocolMessage decoded = codec.decode(json);
                ProtocolMessage again = codec.decode(codec.encode(decoded));
                assertEquals(decoded, again, name);
                assertEquals(decoded.type().wireName(), codec.toLegacyMap(again).get("type"));
            }));
        }
        return tests;
    }

    @Test
    void roundTripsAllTypedDtos() {
        List<ProtocolMessage> messages = List.of(
            new ModeSelectMessage("dedicated", null, null, "玩家A", "c1", "#4ecca3", "#3db892"),
            new InputMessage("jump", "p1", 12L, 1700000000000L, "DEDICATED-MAIN"),
            new StateMessage("{\"players\":{},\"obstacles\":[],\"phase\":\"playing\"}", 42L, Map.of("p1", 11L), "DEDICATED-MAIN", 1L),
            new PingMessage("c1", "p1", "DEDICATED-MAIN", 1L),
            new PongMessage("p1", "DEDICATED-MAIN", 2L),
            new DisconnectMessage("p1", "DEDICATED-MAIN", 3L),
            new ModeConfirmedMessage("dedicated", "DEDICATED-MAIN", "p1", "#4ecca3", "#3db892"),
            new RoomCreatedMessage("ABC123", "p1", "#4ecca3", "#3db892"),
            new JoinedRoomMessage("ABC123", "p1", "#4ecca3", "#3db892"),
            new PlayerJoinedMessage("p2", "B", "#3498db", "#2980b9"),
            new PlayerLeftMessage("p2"),
            new RoomClosedMessage("ABC123"),
            new ErrorMessage("Invalid input"),
            new ModeSelectMessage("dedicated", null, null, "A", "c", null, null, "old-id", "tok-1"),
            new ModeConfirmedMessage("dedicated", "DEDICATED-MAIN", "old-id", "#4ecca3", "#3db892", "tok-2")
        );
        for (ProtocolMessage msg : messages) {
            ProtocolMessage decoded = codec.decode(codec.encode(msg));
            assertEquals(msg, decoded, msg.type().wireName());
        }
    }

    @Test
    void rejectsUnknownTypesWithoutLoadingJavaClassNames() {
        for (String type : List.of("com.sun.rowset.JdbcRowSetImpl", "INPUT", "no_such", "java.lang.RuntimeException")) {
            ProtocolException e = assertThrows(ProtocolException.class,
                    () -> codec.decode("{\"type\":\"" + type + "\",\"playerId\":\"x\"}"));
            assertEquals(ProtocolException.UNKNOWN_TYPE, e.code());
        }
        // 显式白名单解码忽略普通未知 JSON 属性，不触发任何多态构造
        ProtocolMessage msg = codec.decode("{\"type\":\"input\",\"action\":\"jump\",\"@type\":\"java.lang.ProcessBuilder\"}");
        assertInstanceOf(InputMessage.class, msg);
    }

    @Test
    void rejectsMissingAndWrongTypedFields() {
        List<String> bad = List.of(
            "{\"action\":\"jump\"}",
            "{\"type\":null}",
            "{\"type\":123}",
            "{\"type\":\"input\"}",
            "{\"type\":\"input\",\"action\":123}",
            "{\"type\":\"input\",\"action\":\"fly\"}",
            "{\"type\":\"input\",\"sequence\":\"12\"}",
            "{\"type\":\"mode_select\",\"mode\":[]}",
            "{\"type\":\"mode_select\",\"mode\":\"relay\",\"role\":\"hack\"}",
            "{\"type\":\"mode_select\",\"mode\":\"dedicated\",\"fillColor\":\"red\"}",
            "{\"type\":\"state\",\"payload\":123}"
        );
        for (String json : bad) {
            assertThrows(ProtocolException.class, () -> codec.decode(json), json);
        }
    }

    @Test
    void enforcesSizeCollectionNestingAndVersionLimits() {
        ProtocolException big = assertThrows(ProtocolException.class,
                () -> codec.decode("{\"type\":\"ping\",\"padding\":\"" + "x".repeat(70_000) + "\"}"));
        assertEquals(ProtocolException.MESSAGE_TOO_LARGE, big.code());

        StringBuilder nested = new StringBuilder("{\"type\":\"ping\",\"extra\":");
        nested.append("[".repeat(80)).append("1").append("]".repeat(80)).append("}");
        assertThrows(ProtocolException.class, () -> codec.decode(nested.toString()));

        String acks = java.util.stream.IntStream.range(0, 65).mapToObj(i -> "\"k" + i + "\":1").collect(java.util.stream.Collectors.joining(","));
        assertThrows(ProtocolException.class, () -> codec.decode(
                "{\"type\":\"state\",\"inputAcks\":{" + acks + "},\"payload\":\"{\\\"players\\\":{}}\"}"));

        StringBuilder players = new StringBuilder();
        for (int i = 0; i < ProtocolLimits.MAX_PLAYERS + 1; i++) {
            if (i > 0) players.append(',');
            players.append("\"p").append(i).append("\":{}");
        }
        String stateJson = "{\"players\":{" + players + "},\"obstacles\":[]}";
        assertThrows(ProtocolException.class, () -> codec.decode(encodeRawState(stateJson)));

        String version99 = "{\"type\":\"ping\",\"version\":99}";
        assertEquals(ProtocolException.UNSUPPORTED_VERSION,
                assertThrows(ProtocolException.class, () -> codec.decode(version99)).code());
        assertInstanceOf(PingMessage.class, codec.decode("{\"type\":\"ping\",\"version\":1}"));
    }

    private String encodeRawState(String stateJson) {
        try {
            return "{\"type\":\"state\",\"payload\":"
                    + new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(stateJson) + "}";
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
