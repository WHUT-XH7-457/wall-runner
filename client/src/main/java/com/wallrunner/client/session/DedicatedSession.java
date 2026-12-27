package com.wallrunner.client.session;

import com.wallrunner.shared.entity.Player;

import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** Dedicated 模式非权威客户端会话：输入预测、序列确认重放校正与远端插值。 */
public class DedicatedSession extends RemoteAuthoritativeSession {
    public DedicatedSession(String localPlayerId, Player template, SessionNetworkBridge bridge,
                            boolean predictionEnabled, long seed) {
        this(localPlayerId, template, bridge, () -> predictionEnabled, System::nanoTime, seed);
    }

    public DedicatedSession(String localPlayerId, Player template, SessionNetworkBridge bridge,
                            BooleanSupplier predictionEnabled, LongSupplier clockNanos, long seed) {
        super(SessionMode.DEDICATED, localPlayerId, template, bridge, seed, predictionEnabled, clockNanos);
    }
}
