package com.wallrunner.client.session;

import com.wallrunner.shared.entity.Player;

import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** Relay Guest 会话：接收房主快照、插值远端玩家，可选本地输入预测。 */
public class RelayGuestSession extends RemoteAuthoritativeSession {
    public RelayGuestSession(String localPlayerId, Player template, SessionNetworkBridge bridge,
                             boolean predictionEnabled, long seed) {
        this(localPlayerId, template, bridge, () -> predictionEnabled, System::nanoTime, seed);
    }

    public RelayGuestSession(String localPlayerId, Player template, SessionNetworkBridge bridge,
                             BooleanSupplier predictionEnabled, LongSupplier clockNanos, long seed) {
        super(SessionMode.RELAY_GUEST, localPlayerId, template, bridge, seed, predictionEnabled, clockNanos);
    }
}
