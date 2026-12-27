package com.wallrunner.server.ws;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;

/** 对同一 WebSocketSession 的发送加锁，避免多线程并发 sendMessage 破坏帧状态。 */
public final class WebSocketSender {
    private static final Logger LOG = LoggerFactory.getLogger(WebSocketSender.class);

    private WebSocketSender() {}

    public static boolean send(WebSocketSession session, String json) {
        if (session == null || json == null || !session.isOpen()) return false;
        try {
            synchronized (session) {
                if (!session.isOpen()) return false;
                session.sendMessage(new TextMessage(json));
                return true;
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("[WS] Send failed for {}: {}", session.getId(), e.getMessage());
            return false;
        }
    }
}
