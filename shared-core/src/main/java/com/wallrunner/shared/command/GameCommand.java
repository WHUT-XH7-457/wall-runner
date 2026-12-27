package com.wallrunner.shared.command;

import java.util.Objects;

/**
 * 不可变输入命令。网络场景下 playerId 必须由可信会话上下文补全或覆盖。
 * sequence <= 0 表示未携带序列号的旧客户端输入。
 */
public record GameCommand(String playerId, String action, long sequence, long timestamp) {
    public GameCommand {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(action, "action");
        if (playerId.isBlank() || action.isBlank()) throw new IllegalArgumentException("playerId/action must not be blank");
        if (sequence < 0) throw new IllegalArgumentException("sequence must be >= 0");
        if (timestamp < 0) timestamp = 0L;
    }

    public static GameCommand of(String playerId, String action, long sequence) {
        return new GameCommand(playerId, action, sequence, System.currentTimeMillis());
    }

    public GameCommand withPlayerId(String trustedPlayerId) {
        return new GameCommand(trustedPlayerId, action, sequence, timestamp);
    }
}
