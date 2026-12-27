package com.wallrunner.server.service;

import org.springframework.web.socket.WebSocketSession;

import java.util.Map;

/**
 * 会话管理器接口。
 */
public interface ISessionManager {
    void register(WebSocketSession session);
    void unregister(String sessionId);
    void bindRoom(String sessionId, String roomId);
    String getRoomId(String sessionId);
    WebSocketSession getSession(String sessionId);
    Map<String, WebSocketSession> getAllSessions();
    boolean hasSession(String sessionId);

    default void bindPlayer(String sessionId, String playerId) {}
    default String getPlayerId(String sessionId) { return sessionId; }
    default void unbindRoom(String sessionId) {}
    default void unbindIdentity(String sessionId) { unbindRoom(sessionId); }
    default String issueResumeToken(String roomId, String playerId) { return null; }
    default String verifyResumeToken(String roomId, String playerId, String token) { return null; }
    default void revokeResumeToken(String roomId, String playerId) {}
}
