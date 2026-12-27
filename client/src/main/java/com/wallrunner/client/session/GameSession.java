package com.wallrunner.client.session;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.snapshot.GameSnapshot;

/**
 * 客户端游戏会话生命周期契约。
 * deltaTime 单位统一为秒；getSnapshot 返回深度不可变快照。
 */
public interface GameSession extends AutoCloseable {
    void start();
    void tick(double deltaTime);
    void submitInput(GameCommand command);
    GameSnapshot getSnapshot();
    SessionStatus getStatus();
    @Override void close();
}
