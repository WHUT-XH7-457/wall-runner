package com.wallrunner.client.session;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.snapshot.GameSnapshot;

import java.util.Map;

/** 会话向网络层输出的边界接口；测试可注入内存实现。 */
public interface SessionNetworkBridge {
    void sendInput(GameCommand command);
    void sendState(GameSnapshot snapshot, Map<String, Long> inputAcks);

    default void sendDisconnect() {}

    static SessionNetworkBridge noop() {
        return new SessionNetworkBridge() {
            @Override public void sendInput(GameCommand command) {}
            @Override public void sendState(GameSnapshot snapshot, Map<String, Long> inputAcks) {}
        };
    }
}
