package com.wallrunner.server.service;

import org.springframework.stereotype.Service;
import org.springframework.web.socket.WebSocketSession;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebSocket 会话注册表：维护 sessionId → WebSocketSession、绑定房间与绑定玩家身份。
 * playerId 由服务端在加入房间时绑定为真实连接身份，不从后续消息中读取。
 */
@Service
public class SessionManager implements ISessionManager {

    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, String> sessionToRoom = new ConcurrentHashMap<>();
    private final Map<String, String> sessionToPlayer = new ConcurrentHashMap<>();

    public void register(WebSocketSession session) {
        if (session != null && session.getId() != null) sessions.put(session.getId(), session);
    }

    public void unregister(String sessionId) {
        if (sessionId == null) return;
        sessions.remove(sessionId);
        sessionToRoom.remove(sessionId);
        sessionToPlayer.remove(sessionId);
    }

    public void bindRoom(String sessionId, String roomId) {
        if (sessionId != null && roomId != null) sessionToRoom.put(sessionId, roomId);
    }

    public void unbindRoom(String sessionId) {
        if (sessionId != null) sessionToRoom.remove(sessionId);
    }

    public void unbindIdentity(String sessionId) {
        if (sessionId != null) {
            sessionToRoom.remove(sessionId);
            sessionToPlayer.remove(sessionId);
        }
    }

    public void bindPlayer(String sessionId, String playerId) {
        if (sessionId != null && playerId != null) sessionToPlayer.put(sessionId, playerId);
    }

    public String getPlayerId(String sessionId) {
        return sessionToPlayer.get(sessionId);
    }

    public String getRoomId(String sessionId) {
        return sessionToRoom.get(sessionId);
    }

    public WebSocketSession getSession(String sessionId) {
        return sessions.get(sessionId);
    }

    public Map<String, WebSocketSession> getAllSessions() {
        return java.util.Collections.unmodifiableMap(sessions);
    }

    public boolean hasSession(String sessionId) {
        return sessionId != null && sessions.containsKey(sessionId);
    }
}
