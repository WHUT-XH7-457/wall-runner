package com.wallrunner.server.service;

import java.util.Map;

import com.wallrunner.protocol.ProtocolCodec;
import com.wallrunner.protocol.message.InputMessage;
import com.wallrunner.protocol.message.StateMessage;
import com.wallrunner.server.ws.WebSocketSender;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.WebSocketSession;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;

/**
 * Relay 模式：服务端只做受权限约束的消息中继，不运行权威物理。
 * 发送统一经过 WebSocketSender（会话级发送锁）与 ProtocolCodec（类型契约）。
 */
@Service
public class RelayService implements IRelayService {

    private final RoomManager roomManager;
    private final SessionManager sessionManager;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private final ProtocolCodec protocolCodec = new ProtocolCodec();

    public RelayService(RoomManager roomManager, SessionManager sessionManager) {
        this.roomManager = roomManager;
        this.sessionManager = sessionManager;
    }

    @Override
    public String createRoom(String hostSessionId) {
        String roomId = roomManager.createRoom(hostSessionId);
        if (roomId != null) sessionManager.bindRoom(hostSessionId, roomId);
        return roomId;
    }

    @Override
    public String createRoom(String hostSessionId, String customRoomId) {
        if (customRoomId != null && !customRoomId.isEmpty()) {
            if (roomManager.isRoomExists(customRoomId)) return null;
            String roomId = roomManager.createRoom(customRoomId, hostSessionId);
            if (roomId != null) sessionManager.bindRoom(hostSessionId, roomId);
            return roomId;
        }
        return createRoom(hostSessionId);
    }

    @Override
    public boolean joinRoom(String roomId, Player player, WebSocketSession session) {
        boolean ok = roomManager.joinRoom(roomId, player);
        if (ok && session != null) sessionManager.bindRoom(session.getId(), roomId);
        return ok;
    }

    public void notifyHost(String roomId, Map<String, Object> msg) {
        String hostId = roomManager.getHost(roomId);
        if (hostId == null) return;
        WebSocketSession host = sessionManager.getSession(hostId);
        sendMap(host, msg);
    }

    @Override
    public void broadcastFromHost(String roomId, StateMessage stateMsg, WebSocketSession sender) {
        String hostId = roomManager.getHost(roomId);
        if (hostId == null || sender == null || !hostId.equals(sender.getId())) return;
        StateMessage normalized = new StateMessage(stateMsg.payload(), stateMsg.tick(),
                stateMsg.inputAcks(), roomId, stateMsg.timestamp());
        String json = protocolCodec.encode(normalized);
        for (WebSocketSession s : sessionManager.getAllSessions().values()) {
            if (roomId.equals(sessionManager.getRoomId(s.getId())) && s.isOpen()
                    && !s.getId().equals(sender.getId())) {
                WebSocketSender.send(s, json);
            }
        }
    }

    @Override
    public void broadcastFromHost(String roomId, Map<String, Object> msg, WebSocketSession sender) {
        String json = protocolCodec.encodeLegacyMap(msg);
        String hostId = roomManager.getHost(roomId);
        if (hostId == null || sender == null || !hostId.equals(sender.getId())) return;
        for (WebSocketSession s : sessionManager.getAllSessions().values()) {
            if (roomId.equals(sessionManager.getRoomId(s.getId())) && s.isOpen()
                    && !s.getId().equals(sender.getId())) {
                WebSocketSender.send(s, json);
            }
        }
    }

    public void broadcastToRoom(String roomId, Map<String, Object> msg, String excludeSessionId) {
        String json = protocolCodec.encodeLegacyMap(msg);
        for (WebSocketSession s : sessionManager.getAllSessions().values()) {
            if (roomId.equals(sessionManager.getRoomId(s.getId())) && s.isOpen()
                    && !s.getId().equals(excludeSessionId)) {
                WebSocketSender.send(s, json);
            }
        }
    }

    @Override
    public void relayInput(String roomId, InputMessage inputMsg, WebSocketSession sender) {
        if (sender == null || !roomManager.isRoomExists(roomId)) return;
        if (!roomManager.getRoomMembers(roomId).contains(inputMsg.playerId())) return;
        String hostId = roomManager.getHost(roomId);
        if (hostId == null || hostId.equals(sender.getId())) return;
        WebSocketSession host = sessionManager.getSession(hostId);
        if (host != null && host.isOpen()) {
            InputMessage normalized = new InputMessage(inputMsg.action(), inputMsg.playerId(),
                    inputMsg.sequence(), inputMsg.timestamp(), roomId);
            WebSocketSender.send(host, protocolCodec.encode(normalized));
        }
    }

    @Override
    public void relayInput(String roomId, Map<String, Object> msg, WebSocketSession sender) {
        InputMessage typed = (InputMessage) protocolCodec.decodeMap(msg);
        relayInput(roomId, typed, sender);
    }

    @Override
    public void leave(String sessionId) {
        String roomId = sessionManager.getRoomId(sessionId);
        if (roomId != null) roomManager.leaveRoom(roomId, sessionId);
        sessionManager.unregister(sessionId);
    }

    private void sendMap(WebSocketSession session, Map<String, Object> msg) {
        if (session == null || !session.isOpen()) return;
        try {
            WebSocketSender.send(session, objectMapper.writeValueAsString(msg));
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(RelayService.class).warn("Relay map send failed", e);
        }
    }
}
