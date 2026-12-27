package com.wallrunner.server.service;

import com.wallrunner.shared.entity.Player;
import org.springframework.web.socket.WebSocketSession;

import java.util.Map;
import java.util.LinkedHashMap;
import com.wallrunner.protocol.message.StateMessage;
import com.wallrunner.protocol.message.InputMessage;

/**
 * P2P 转发服务接口。
 */
public interface IRelayService {
    String createRoom(String hostSessionId);
    String createRoom(String hostSessionId, String customRoomId);
    boolean joinRoom(String roomId, Player player, WebSocketSession session);
    void broadcastFromHost(String roomId, Map<String, Object> stateMsg, WebSocketSession sender);
    void relayInput(String roomId, Map<String, Object> inputMsg, WebSocketSession sender);
    void leave(String sessionId);

    default void broadcastFromHost(String roomId, StateMessage stateMsg, WebSocketSession sender) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", "state");
        map.put("payload", stateMsg.payload());
        if (stateMsg.tick() != null) map.put("tick", stateMsg.tick());
        if (stateMsg.inputAcks() != null && !stateMsg.inputAcks().isEmpty()) map.put("inputAcks", stateMsg.inputAcks());
        broadcastFromHost(roomId, map, sender);
    }

    default void relayInput(String roomId, InputMessage inputMsg, WebSocketSession sender) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", "input");
        map.put("action", inputMsg.action());
        map.put("playerId", inputMsg.playerId());
        if (inputMsg.sequence() != null) map.put("sequence", inputMsg.sequence());
        if (inputMsg.timestamp() != null) map.put("timestamp", inputMsg.timestamp());
        relayInput(roomId, map, sender);
    }
}
