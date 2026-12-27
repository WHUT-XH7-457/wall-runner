package com.wallrunner.server.handler;

import java.util.HashSet;
import java.util.Set;

import com.wallrunner.protocol.ProtocolCodec;
import com.wallrunner.protocol.ProtocolException;
import com.wallrunner.protocol.ProtocolMessage;
import com.wallrunner.protocol.message.*;
import com.wallrunner.server.service.*;
import com.wallrunner.server.ws.WebSocketSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import com.wallrunner.shared.constants.GameConstants;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;

/**
 * WebSocket 网关：ProtocolCodec 强类型解码 + 会话绑定权限校验 + 服务分发。
 * 身份与房间一律取自服务端会话上下文，不信任消息中的 clientId/playerId/roomId。
 */
@Component
public class GameWebSocketHandler extends TextWebSocketHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GameWebSocketHandler.class);

    private final ProtocolCodec codec = new ProtocolCodec();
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
        String playerId = boundPlayerId(sid);
        if (roomId != null && playerId != null) {
            if (dedicatedService.hasRoom(roomId)) {
                dedicatedService.leavePlayer(roomId, playerId);
                broadcastToRoom(roomId, new PlayerLeftMessage(playerId), sid);
            } else {
                roomManager.leaveRoom(roomId, playerId);
                if (roomManager.isRoomExists(roomId)) {
                    broadcastToRoom(roomId, new PlayerLeftMessage(playerId), sid);
                }
                cleanupClosedRoom(roomId);
            }
        }
        sessionManager.unregister(sid);
        LOG.info("[WS] Disconnected: {}", sid);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        if (session == null || message == null) return;
        try {
            ProtocolMessage decoded = codec.decode(message.getPayload());
            route(session, decoded);
        } catch (ProtocolException e) {
            sendError(session, e.safeMessage());
        } catch (Exception e) {
            LOG.warn("[WS] Unexpected message error from {}: {}", session.getId(), e.getMessage());
            sendError(session, "Invalid message format");
        }
    }

    private void route(WebSocketSession session, ProtocolMessage msg) {
        switch (msg.type()) {
            case MODE_SELECT -> handleModeSelect(session, (ModeSelectMessage) msg);
            case INPUT -> handleInput(session, (InputMessage) msg);
            case STATE -> handleStateForward(session, (StateMessage) msg);
            case PING -> handlePing(session, (PingMessage) msg);
            case PONG -> handlePong(session, (PongMessage) msg);
            case DISCONNECT -> handleClientDisconnect(session, (DisconnectMessage) msg);
            default -> throw new ProtocolException(ProtocolException.INVALID_FIELD, "Unexpected client message type");
        }
    }

    private void handleModeSelect(WebSocketSession session, ModeSelectMessage msg) {
        String sid = session.getId();
        String boundRoom = sessionManager.getRoomId(sid);
        if (boundRoom != null) {
            throw new ProtocolException(ProtocolException.INVALID_FIELD, "Connection already joined a room");
        }
        String name = msg.name() != null && !msg.name().isBlank() ? msg.name() : "玩家";
        boolean customColors = msg.fillColor() != null && !msg.fillColor().isEmpty();

        if ("dedicated".equals(msg.mode())) {
            String dedRoomId = dedicatedService.getOrCreateRoom();
            String playerId = resolvePlayerIdForRoom(sid, msg, dedRoomId);
            Player player = new Player(playerId, name);
            if (customColors) {
                player.setFillColor(msg.fillColor());
                player.setStrokeColor(msg.strokeColor());
            } else if (playerId.equals(sid)) {
                assignUniqueColor(player, dedRoomId);
            }
            dedicatedService.join(dedRoomId, player, session);
            bindIdentity(session, dedRoomId, playerId);
            String token = sessionManager.issueResumeToken(dedRoomId, playerId);
            reply(session, new ModeConfirmedMessage("dedicated", dedRoomId, playerId,
                    player.getFillColor(), player.getStrokeColor(), token));
            broadcastToRoom(dedRoomId,
                    new PlayerJoinedMessage(playerId, name, player.getFillColor(), player.getStrokeColor()), sid);
            return;
        }

        if ("create".equals(msg.role())) {
            Player player = new Player(sid, name);
            if (customColors) {
                player.setFillColor(msg.fillColor());
                player.setStrokeColor(msg.strokeColor());
            } else {
                assignUniqueColor(player, msg.roomId());
            }
            String rid = relayService.createRoom(sid, msg.roomId());
            if (rid == null) throw new ProtocolException(ProtocolException.INVALID_FIELD, "房间码已被使用");
            relayService.joinRoom(rid, player, session);
            bindIdentity(session, rid, sid);
            String token = sessionManager.issueResumeToken(rid, sid);
            reply(session, new RoomCreatedMessage(rid, sid, player.getFillColor(), player.getStrokeColor(), token));
        } else {
            String roomId = msg.roomId();
            if (!roomManager.isRoomExists(roomId)) {
                throw new ProtocolException(ProtocolException.INVALID_FIELD, "房间不存在");
            }
            String playerId = resolvePlayerIdForRoom(sid, msg, roomId);
            Player player = new Player(playerId, name);
            if (customColors) {
                player.setFillColor(msg.fillColor());
                player.setStrokeColor(msg.strokeColor());
            } else if (playerId.equals(sid)) {
                assignUniqueColor(player, roomId);
            }
            if (!relayService.joinRoom(roomId, player, session)) {
                throw new ProtocolException(ProtocolException.INVALID_FIELD, "加入房间失败");
            }
            bindIdentity(session, roomId, playerId);
            String token = sessionManager.issueResumeToken(roomId, playerId);
            reply(session, new JoinedRoomMessage(roomId, playerId, player.getFillColor(), player.getStrokeColor(), token));
            broadcastToRoom(roomId,
                    new PlayerJoinedMessage(playerId, name, player.getFillColor(), player.getStrokeColor()), sid);
        }
    }

    private void handleInput(WebSocketSession session, InputMessage msg) {
        BoundContext ctx = requireBoundContext(session);
        rejectMismatchedRoom(msg.roomId(), ctx.roomId());
        if (msg.playerId() != null && !msg.playerId().equals(ctx.playerId())) {
            throw new ProtocolException(ProtocolException.INVALID_FIELD, "Player identity mismatch");
        }
        if (dedicatedService.hasRoom(ctx.roomId())) {
            if (!dedicatedService.isRoomMember(ctx.roomId(), ctx.playerId())) {
                throw new ProtocolException(ProtocolException.INVALID_FIELD, "Not a member of the bound room");
            }
            if (dedicatedService.isPlayerDisconnected(ctx.roomId(), ctx.playerId())) {
                throw new ProtocolException(ProtocolException.INVALID_FIELD, "Player is disconnected");
            }
            dedicatedService.handleInput(ctx.roomId(), ctx.playerId(), msg.action(),
                    msg.sequence() != null ? msg.sequence() : 0L);
            return;
        }
        GameState state = roomManager.getRoom(ctx.roomId());
        Player player = state != null ? state.getPlayers().get(ctx.playerId()) : null;
        if (player == null) throw new ProtocolException(ProtocolException.INVALID_FIELD, "Not a member of the bound room");
        if (player.isDisconnected()) throw new ProtocolException(ProtocolException.INVALID_FIELD, "Player is disconnected");
        String hostId = roomManager.getHost(ctx.roomId());
        if (ctx.sid().equals(hostId)) return; // 房主本地权威输入由房主本地会话处理
        InputMessage canonical = new InputMessage(msg.action(), ctx.playerId(), msg.sequence(), msg.timestamp(), ctx.roomId());
        relayService.relayInput(ctx.roomId(), canonical, session);
    }

    private void handleStateForward(WebSocketSession session, StateMessage msg) {
        BoundContext ctx = requireBoundContext(session);
        rejectMismatchedRoom(msg.roomId(), ctx.roomId());
        String hostId = roomManager.getHost(ctx.roomId());
        if (hostId == null || !hostId.equals(ctx.sid())) {
            throw new ProtocolException(ProtocolException.INVALID_FIELD, "Only relay host can publish state");
        }
        StateMessage canonical = new StateMessage(msg.payload(), msg.tick(), msg.inputAcks(), ctx.roomId(), msg.timestamp());
        relayService.broadcastFromHost(ctx.roomId(), canonical, session);
    }

    private void handlePing(WebSocketSession session, PingMessage msg) {
        String sid = session.getId();
        String roomId = sessionManager.getRoomId(sid);
        String playerId = boundPlayerId(sid);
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
        reply(session, new PongMessage(null, null, null));
    }

    private void handlePong(WebSocketSession session, PongMessage msg) {
        BoundContext ctx = requireBoundContext(session);
        rejectMismatchedRoom(msg.roomId(), ctx.roomId());
        if (msg.playerId() != null && !msg.playerId().equals(ctx.playerId())) {
            throw new ProtocolException(ProtocolException.INVALID_FIELD, "Player identity mismatch");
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

    private void handleClientDisconnect(WebSocketSession session, DisconnectMessage msg) {
        BoundContext ctx = requireBoundContext(session);
        rejectMismatchedRoom(msg.roomId(), ctx.roomId());
        if (msg.playerId() != null && !msg.playerId().equals(ctx.playerId())) {
            throw new ProtocolException(ProtocolException.INVALID_FIELD, "Player identity mismatch");
        }
        if (dedicatedService.hasRoom(ctx.roomId())) {
            dedicatedService.leavePlayer(ctx.roomId(), ctx.playerId());
        } else {
            roomManager.leaveRoom(ctx.roomId(), ctx.playerId());
        }
        sessionManager.revokeResumeToken(ctx.roomId(), ctx.playerId());
        sessionManager.unbindIdentity(session.getId());
        cleanupClosedRoom(ctx.roomId());
    }

    private String resolvePlayerIdForRoom(String sid, ModeSelectMessage msg, String targetRoomId) {
        if (msg.resumePlayerId() == null) return sid;
        String resolved = sessionManager.verifyResumeToken(targetRoomId, msg.resumePlayerId(), msg.resumeToken());
        if (resolved == null) {
            throw new ProtocolException(ProtocolException.INVALID_FIELD, "Invalid or expired resume credentials");
        }
        return resolved;
    }

    private void bindIdentity(WebSocketSession session, String roomId, String playerId) {
        sessionManager.bindRoom(session.getId(), roomId);
        sessionManager.bindPlayer(session.getId(), playerId);
    }

    private String boundPlayerId(String sessionId) {
        return sessionManager.getPlayerId(sessionId);
    }

    private void cleanupClosedRoom(String roomId) {
        if (roomManager.isRoomExists(roomId)) return;
        String json = codec.encode(new RoomClosedMessage(roomId));
        for (WebSocketSession s : sessionManager.getAllSessions().values()) {
            if (roomId.equals(sessionManager.getRoomId(s.getId()))) {
                sessionManager.unbindIdentity(s.getId());
                WebSocketSender.send(s, json);
            }
        }
    }

    private BoundContext requireBoundContext(WebSocketSession session) {
        String sid = session.getId();
        String roomId = sessionManager.getRoomId(sid);
        String playerId = boundPlayerId(sid);
        if (roomId == null || playerId == null) {
            throw new ProtocolException(ProtocolException.INVALID_FIELD, "Session is not bound to a room");
        }
        return new BoundContext(sid, roomId, playerId);
    }

    private void rejectMismatchedRoom(String msgRoomId, String boundRoomId) {
        if (msgRoomId != null && !msgRoomId.equals(boundRoomId)) {
            throw new ProtocolException(ProtocolException.INVALID_FIELD, "Cross-room operation denied");
        }
    }

    private record BoundContext(String sid, String roomId, String playerId) {}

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

    private void reply(WebSocketSession session, ProtocolMessage msg) {
        WebSocketSender.send(session, codec.encode(msg));
    }

    private void sendError(WebSocketSession session, String error) {
        String message = error == null ? "Invalid message" : error;
        if (message.length() > 200) message = message.substring(0, 200);
        WebSocketSender.send(session, codec.encode(new ErrorMessage(message)));
    }

    private void broadcastToRoom(String roomId, ProtocolMessage msg, String excludeSessionId) {
        String json = codec.encode(msg);
        for (WebSocketSession s : sessionManager.getAllSessions().values()) {
            if (roomId.equals(sessionManager.getRoomId(s.getId())) && s.isOpen()
                    && !s.getId().equals(excludeSessionId)) {
                WebSocketSender.send(s, json);
            }
        }
    }
}
