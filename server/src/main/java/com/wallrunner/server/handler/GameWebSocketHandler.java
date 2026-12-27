package com.wallrunner.server.handler;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wallrunner.server.service.DedicatedService;
import com.wallrunner.server.service.IDedicatedService;
import com.wallrunner.server.service.IRelayService;
import com.wallrunner.server.service.IRoomManager;
import com.wallrunner.server.service.ISessionManager;
import com.wallrunner.server.service.RoomManager;
import com.wallrunner.shared.constants.GameConstants;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;

/**
 * WebSocket 入口网关：只负责连接会话绑定、参数校验和路由，不执行游戏物理。
 * 玩家身份始终取服务端绑定的 session 身份，拒绝消息中不匹配的 playerId/roomId。
 */
@Component
public class GameWebSocketHandler extends TextWebSocketHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GameWebSocketHandler.class);
    public static final int MAX_MESSAGE_CHARS = 65_536;
    private static final int MAX_NAME_CHARS = 64;
    private static final Set<String> INPUT_ACTIONS = Set.of("jump", "start", "pause", "resume", "respawn");

    private final ObjectMapper objectMapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private final ISessionManager sessionManager;
    private final IRoomManager roomManager;
    private final IDedicatedService dedicatedService;
    private final IRelayService relayService;

    public GameWebSocketHandler(ISessionManager sessionManager,
                                IRoomManager roomManager,
                                IDedicatedService dedicatedService,
                                IRelayService relayService) {
        this.sessionManager = sessionManager;
        this.roomManager = roomManager;
        this.dedicatedService = dedicatedService;
        this.relayService = relayService;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessionManager.register(session);
        LOG.info("[WS] Connected: {}", session.getId());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String sid = session.getId();
        String roomId = sessionManager.getRoomId(sid);
        String boundPlayerId = boundPlayerId(sid);
        if (roomId != null && boundPlayerId != null) {
            roomManager.leaveRoom(roomId, boundPlayerId);
            cleanupClosedRoom(roomId);
        }
        sessionManager.unregister(sid);
        LOG.info("[WS] Disconnected: {}", sid);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        if (session == null || message == null) return;
        String payload = message.getPayload();
        if (payload == null || payload.isEmpty() || payload.length() > MAX_MESSAGE_CHARS) {
            sendError(session, "Message size invalid");
            return;
        }
        try {
            Object parsed = objectMapper.readValue(payload, Object.class);
            if (!(parsed instanceof Map<?, ?> rawMap)) {
                sendError(session, "Message must be a JSON object");
                return;
            }
            Map<String, Object> msg = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : rawMap.entrySet()) {
                if (!(e.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("Invalid JSON field name");
                }
                msg.put(key, e.getValue());
            }
            route(session, msg);
        } catch (IllegalArgumentException e) {
            sendError(session, e.getMessage() != null ? e.getMessage() : "Invalid message");
        } catch (Exception e) {
            LOG.warn("[WS] Message handling error from {}: {}", session.getId(), e.getMessage());
            sendError(session, "Invalid message format");
        }
    }

    private void route(WebSocketSession session, Map<String, Object> msg) {
        String type = requireString(msg, "type", false);
        if (type == null || type.isEmpty()) throw new IllegalArgumentException("Missing message type");
        switch (type) {
            case "mode_select" -> handleModeSelect(session, msg);
            case "input" -> handleInput(session, msg);
            case "state" -> handleStateForward(session, msg);
            case "ping" -> handlePing(session, msg);
            case "pong" -> handlePong(session, msg);
            case "disconnect" -> handleClientDisconnect(session, msg);
            default -> sendError(session, "Unknown message type: " + type);
        }
    }

    private void handleModeSelect(WebSocketSession session, Map<String, Object> msg) {
        String sid = session.getId();
        String boundRoom = sessionManager.getRoomId(sid);
        if (boundRoom != null) {
            throw new IllegalArgumentException("Connection is already bound to room " + boundRoom);
        }
        String mode = optionalString(msg, "mode");
        String role = optionalString(msg, "role");
        String roomId = optionalString(msg, "roomId");
        String name = msg.containsKey("name") ? optionalString(msg, "name") : "玩家";
        if (name == null || name.isBlank()) name = "玩家";
        if (name.length() > MAX_NAME_CHARS) throw new IllegalArgumentException("Player name too long");
        if (roomId != null && !roomId.matches("[A-Za-z0-9-]{1,64}")) {
            throw new IllegalArgumentException("Invalid roomId");
        }
        optionalString(msg, "clientId"); // 类型校验，但不作为可信身份使用

        Player player = new Player(sid, name);
        applyColor(player, msg);

        if ("dedicated".equals(mode)) {
            String dedRoomId = dedicatedService.getOrCreateRoom();
            boolean isLateJoin = dedicatedService.isRoomActive(dedRoomId);
            dedicatedService.join(dedRoomId, player, session);
            bindIdentity(session, dedRoomId, sid);
            Map<String, Object> confirmation = new LinkedHashMap<>();
            confirmation.put("type", "mode_confirmed");
            confirmation.put("mode", "dedicated");
            confirmation.put("roomId", dedRoomId);
            confirmation.put("playerId", sid);
            confirmation.put("fillColor", player.getFillColor());
            confirmation.put("strokeColor", player.getStrokeColor());
            reply(session, confirmation);
            if (isLateJoin) {
                broadcastToRoom(dedRoomId, playerNotice("player_joined", player, name), sid);
            }
        } else if ("relay".equals(mode)) {
            if ("create".equals(role)) {
                assignUniqueColor(player, roomId);
                String rid = relayService.createRoom(sid, roomId);
                if (rid == null) throw new IllegalArgumentException("房间码已被使用");
                relayService.joinRoom(rid, player, session);
                bindIdentity(session, rid, sid);
                Map<String, Object> reply = new LinkedHashMap<>();
                reply.put("type", "room_created");
                reply.put("roomId", rid);
                reply.put("playerId", sid);
                reply.put("fillColor", player.getFillColor());
                reply.put("strokeColor", player.getStrokeColor());
                reply(session, reply);
            } else if ("join".equals(role)) {
                if (roomId == null || roomId.isEmpty()) throw new IllegalArgumentException("请输入房间号");
                if (!roomManager.isRoomExists(roomId)) throw new IllegalArgumentException("房间不存在");
                assignUniqueColor(player, roomId);
                if (!relayService.joinRoom(roomId, player, session)) {
                    throw new IllegalArgumentException("加入房间失败");
                }
                bindIdentity(session, roomId, sid);
                Map<String, Object> reply = new LinkedHashMap<>();
                reply.put("type", "joined_room");
                reply.put("roomId", roomId);
                reply.put("playerId", sid);
                reply.put("fillColor", player.getFillColor());
                reply.put("strokeColor", player.getStrokeColor());
                reply(session, reply);
                broadcastToRoom(roomId, playerNotice("player_joined", player, name), sid);
            } else {
                throw new IllegalArgumentException("Invalid relay role");
            }
        } else {
            throw new IllegalArgumentException("Invalid mode");
        }
    }

    private void handleInput(WebSocketSession session, Map<String, Object> msg) {
        BoundContext ctx = requireBoundContext(session);
        rejectMismatchedRoom(msg, ctx.roomId());
        String msgPlayerId = optionalString(msg, "playerId");
        if (msgPlayerId != null && !msgPlayerId.equals(ctx.playerId())) {
            throw new IllegalArgumentException("Player identity mismatch");
        }
        String action = requireString(msg, "action", true);
        if (!INPUT_ACTIONS.contains(action)) throw new IllegalArgumentException("Invalid input action");

        GameState state = roomManager.getRoom(ctx.roomId());
        Player player = state != null ? state.getPlayers().get(ctx.playerId()) : null;
        if (player == null) throw new IllegalArgumentException("Not a member of the bound room");
        if (player.isDisconnected()) throw new IllegalArgumentException("Player is disconnected");

        if (ctx.roomId().startsWith("DEDICATED")) {
            dedicatedService.handleInput(ctx.roomId(), ctx.playerId(), action);
            return;
        }
        String hostId = roomManager.getHost(ctx.roomId());
        if (ctx.sid().equals(hostId)) {
            // 房主本地权威输入由房主会话本地处理，服务端不重复执行
            return;
        }
        Map<String, Object> forwarded = new LinkedHashMap<>(msg);
        forwarded.put("type", "input");
        forwarded.put("roomId", ctx.roomId());
        forwarded.put("playerId", ctx.playerId());
        forwarded.put("action", action);
        relayService.relayInput(ctx.roomId(), forwarded, session);
    }

    private void handleStateForward(WebSocketSession session, Map<String, Object> msg) {
        BoundContext ctx = requireBoundContext(session);
        rejectMismatchedRoom(msg, ctx.roomId());
        String hostId = roomManager.getHost(ctx.roomId());
        if (hostId == null || !hostId.equals(ctx.sid())) {
            throw new IllegalArgumentException("Only relay host can publish state");
        }
        Object payload = msg.get("payload");
        if (!(payload instanceof String) && !(payload instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("State payload must be a JSON string or object");
        }
        String payloadJson;
        try {
            payloadJson = payload instanceof String s ? s : objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid state payload");
        }
        if (payloadJson.length() > MAX_MESSAGE_CHARS) throw new IllegalArgumentException("State payload too large");
        Map<String, Object> forwarded = new LinkedHashMap<>();
        forwarded.put("type", "state");
        forwarded.put("roomId", ctx.roomId());
        forwarded.put("payload", payloadJson);
        if (msg.get("tick") instanceof Number n) forwarded.put("tick", n.longValue());
        if (msg.get("inputAcks") instanceof Map<?, ?> acks && acks.size() <= 64) {
            forwarded.put("inputAcks", new LinkedHashMap<>(acks));
        }
        relayService.broadcastFromHost(ctx.roomId(), forwarded, session);
    }

    private void handlePing(WebSocketSession session, Map<String, Object> msg) {
        String sid = session.getId();
        String roomId = sessionManager.getRoomId(sid);
        String playerId = boundPlayerId(sid);
        rejectMismatchedRoom(msg, roomId);
        if (roomId != null && playerId != null) {
            if (dedicatedService instanceof DedicatedService ds) {
                ds.updateHeartbeat(roomId, playerId, false);
            } else {
                GameState state = roomManager.getRoom(roomId);
                Player p = state != null ? state.getPlayers().get(playerId) : null;
                if (p != null) {
                    p.setLastPingTime(System.currentTimeMillis());
                    p.setDisconnected(false);
                }
            }
        }
        reply(session, Map.of("type", "pong"));
    }

    private void handlePong(WebSocketSession session, Map<String, Object> msg) {
        BoundContext ctx = requireBoundContext(session);
        rejectMismatchedRoom(msg, ctx.roomId());
        String msgPlayerId = optionalString(msg, "playerId");
        if (msgPlayerId != null && !msgPlayerId.equals(ctx.playerId())) {
            throw new IllegalArgumentException("Player identity mismatch");
        }
        if (dedicatedService instanceof DedicatedService ds) {
            ds.updateHeartbeat(ctx.roomId(), ctx.playerId(), true);
        } else {
            GameState state = roomManager.getRoom(ctx.roomId());
            Player p = state != null ? state.getPlayers().get(ctx.playerId()) : null;
            if (p != null) {
                p.setLastPingTime(System.currentTimeMillis());
                p.setPingAcknowledged(true);
            }
        }
    }

    private void handleClientDisconnect(WebSocketSession session, Map<String, Object> msg) {
        BoundContext ctx = requireBoundContext(session);
        rejectMismatchedRoom(msg, ctx.roomId());
        String msgPlayerId = optionalString(msg, "playerId");
        if (msgPlayerId != null && !msgPlayerId.equals(ctx.playerId())) {
            throw new IllegalArgumentException("Player identity mismatch");
        }
        roomManager.leaveRoom(ctx.roomId(), ctx.playerId());
        unbindIdentity(session.getId());
        cleanupClosedRoom(ctx.roomId());
    }

    private void bindIdentity(WebSocketSession session, String roomId, String playerId) {
        sessionManager.bindRoom(session.getId(), roomId);
        sessionManager.bindPlayer(session.getId(), playerId);
    }

    private void unbindIdentity(String sessionId) {
        sessionManager.unbindIdentity(sessionId);
    }

    private String boundPlayerId(String sessionId) {
        return sessionManager.getPlayerId(sessionId);
    }

    private void cleanupClosedRoom(String roomId) {
        if (roomManager.isRoomExists(roomId)) return;
        for (WebSocketSession s : sessionManager.getAllSessions().values()) {
            if (roomId.equals(sessionManager.getRoomId(s.getId()))) {
                sessionManager.unbindRoom(s.getId());
                reply(s, Map.of("type", "room_closed", "roomId", roomId));
            }
        }
    }

    private BoundContext requireBoundContext(WebSocketSession session) {
        String sid = session.getId();
        String roomId = sessionManager.getRoomId(sid);
        String playerId = boundPlayerId(sid);
        if (roomId == null || playerId == null) throw new IllegalArgumentException("Session is not bound to a room");
        return new BoundContext(sid, roomId, playerId);
    }

    private void rejectMismatchedRoom(Map<String, Object> msg, String boundRoomId) {
        String msgRoomId = optionalString(msg, "roomId");
        if (msgRoomId != null && !msgRoomId.equals(boundRoomId)) {
            throw new IllegalArgumentException("Cross-room operation denied");
        }
    }

    private record BoundContext(String sid, String roomId, String playerId) {}

    private void applyColor(Player player, Map<String, Object> msg) {
        String fill = optionalString(msg, "fillColor");
        String stroke = optionalString(msg, "strokeColor");
        if (fill != null && !fill.isEmpty() || stroke != null && !stroke.isEmpty()) {
            if (fill == null || stroke == null || !isHexColor(fill) || !isHexColor(stroke)) {
                throw new IllegalArgumentException("Invalid color format");
            }
            player.setFillColor(fill);
            player.setStrokeColor(stroke);
        } else {
            player.setFillColor(GameConstants.PLAYER_COLOR_PAIRS[0][0]);
            player.setStrokeColor(GameConstants.PLAYER_COLOR_PAIRS[0][1]);
        }
    }

    private boolean isHexColor(String value) {
        return value.matches("#[0-9A-Fa-f]{6}");
    }

    private String requireString(Map<String, Object> msg, String key, boolean required) {
        String value = optionalString(msg, key);
        if (required && (value == null || value.isEmpty())) throw new IllegalArgumentException("Missing field: " + key);
        return value;
    }

    private String optionalString(Map<String, Object> msg, String key) {
        Object value = msg.get(key);
        if (value == null) return null;
        if (!(value instanceof String s)) throw new IllegalArgumentException("Field must be string: " + key);
        return s;
    }

    private Map<String, Object> playerNotice(String type, Player player, String name) {
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("type", type);
        msg.put("playerId", player.getId());
        msg.put("name", name);
        msg.put("fillColor", player.getFillColor());
        msg.put("strokeColor", player.getStrokeColor());
        return msg;
    }

    private void assignUniqueColor(Player player, String roomId) {
        Set<String> usedColors = new HashSet<>();
        if (roomId != null && roomManager.isRoomExists(roomId)) {
            GameState state = roomManager.getRoom(roomId);
            if (state != null) {
                for (Player p : state.getPlayers().values()) {
                    if (p.getFillColor() != null) usedColors.add(p.getFillColor());
                }
            }
        }
        for (String[] pair : GameConstants.PLAYER_COLOR_PAIRS) {
            if (!usedColors.contains(pair[0])) {
                player.setFillColor(pair[0]);
                player.setStrokeColor(pair[1]);
                return;
            }
        }
        int idx = Math.floorMod(player.getId().hashCode(), GameConstants.PLAYER_COLOR_PAIRS.length);
        player.setFillColor(GameConstants.PLAYER_COLOR_PAIRS[idx][0]);
        player.setStrokeColor(GameConstants.PLAYER_COLOR_PAIRS[idx][1]);
    }

    private void reply(WebSocketSession session, Map<String, Object> msg) {
        try {
            sendSafely(session, new TextMessage(objectMapper.writeValueAsString(msg)));
        } catch (Exception e) {
            LOG.warn("[WS] Serialize reply failed: {}", e.getMessage());
        }
    }

    private void sendError(WebSocketSession session, String error) {
        reply(session, Map.of("type", "error", "message", error == null ? "Invalid message" : error));
    }

    private void sendSafely(WebSocketSession session, TextMessage message) throws IOException {
        synchronized (session) {
            if (session.isOpen()) session.sendMessage(message);
        }
    }

    private void broadcastToRoom(String roomId, Map<String, Object> msg, String excludeSessionId) {
        try {
            TextMessage tm = new TextMessage(objectMapper.writeValueAsString(msg));
            for (WebSocketSession s : sessionManager.getAllSessions().values()) {
                if (roomId.equals(sessionManager.getRoomId(s.getId())) && s.isOpen()
                        && !s.getId().equals(excludeSessionId)) {
                    sendSafely(s, tm);
                }
            }
        } catch (Exception e) {
            LOG.warn("[WS] Broadcast failed for {}: {}", roomId, e.getMessage());
        }
    }

}
