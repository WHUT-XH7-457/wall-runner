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
    private final Map<String, String> playerToSession = new ConcurrentHashMap<>();
    private final Map<String, ResumeEntry> resumeTokens = new ConcurrentHashMap<>();
    private final java.security.SecureRandom secureRandom = new java.security.SecureRandom();
    private static final long RESUME_TTL_MS = 120_000L;

    private record ResumeEntry(byte[] sha256, long expiresAt) {}

    public void register(WebSocketSession session) {
        if (session != null && session.getId() != null) sessions.put(session.getId(), session);
    }

    public void unregister(String sessionId) {
        if (sessionId == null) return;
        sessions.remove(sessionId);
        sessionToRoom.remove(sessionId);
        String playerId = sessionToPlayer.remove(sessionId);
        if (playerId != null) playerToSession.remove(playerId, sessionId);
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
            String oldPlayer = sessionToPlayer.remove(sessionId);
            if (oldPlayer != null) playerToSession.remove(oldPlayer, sessionId);
        }
    }

    public void bindPlayer(String sessionId, String playerId) {
        if (sessionId != null && playerId != null) {
            sessionToPlayer.put(sessionId, playerId);
            playerToSession.put(playerId, sessionId);
        }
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

    public WebSocketSession getSessionForPlayer(String roomId, String playerId) {
        String sid = playerToSession.get(playerId);
        if (sid == null || (roomId != null && !roomId.equals(getRoomId(sid)))) return null;
        return sessions.get(sid);
    }

    /** 签发一次性轮换的重连凭证；返回给客户端的原始 token 不落库，只存 SHA-256。 */
    public String issueResumeToken(String roomId, String playerId) {
        try {
            byte[] raw = new byte[24];
            secureRandom.nextBytes(raw);
            String token = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            resumeTokens.put(resumeKey(roomId, playerId), new ResumeEntry(hash, System.currentTimeMillis() + RESUME_TTL_MS));
            return token;
        } catch (Exception e) {
            throw new IllegalStateException("Unable to issue resume token", e);
        }
    }

    public String verifyResumeToken(String roomId, String playerId, String token) {
        if (roomId == null || playerId == null || token == null || token.length() > 256) return null;
        ResumeEntry entry = resumeTokens.get(resumeKey(roomId, playerId));
        if (entry == null || entry.expiresAt() < System.currentTimeMillis()) {
            resumeTokens.remove(resumeKey(roomId, playerId));
            return null;
        }
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (!java.security.MessageDigest.isEqual(hash, entry.sha256())) return null;
        } catch (Exception e) {
            return null;
        }
        String activeSessionId = playerToSession.get(playerId);
        if (activeSessionId != null) {
            WebSocketSession active = sessions.get(activeSessionId);
            if (active != null && active.isOpen()) return null;
        }
        return playerId;
    }

    public void revokeResumeToken(String roomId, String playerId) {
        if (roomId != null && playerId != null) resumeTokens.remove(resumeKey(roomId, playerId));
    }

    private static String resumeKey(String roomId, String playerId) { return roomId + "|" + playerId; }

    public record BindingStats(int sessions, int roomBindings, int playerBindings,
                               int playerReverseBindings, int resumeTokens) {}

    public BindingStats getBindingStats() {
        return new BindingStats(sessions.size(), sessionToRoom.size(), sessionToPlayer.size(),
                playerToSession.size(), resumeTokens.size());
    }

    public boolean hasSession(String sessionId) {
        return sessionId != null && sessions.containsKey(sessionId);
    }
}
