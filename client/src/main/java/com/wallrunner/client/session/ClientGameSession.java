package com.wallrunner.client.session;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.snapshot.GameSnapshot;

import java.util.Map;

/** GameController 与具体模式会话之间的内部扩展边界。 */
public interface ClientGameSession extends GameSession {
    SessionMode getMode();
    String getLocalPlayerId();
    boolean isAuthoritative();
    void confirmPlayerId(String playerId);

    default void offerAuthoritativeState(GameState state, long tick, Map<String, Long> inputAcks) {}
    default void offerRelayInput(GameCommand command) {}
    default void offerPlayerJoined(Player player) {}
    default void offerPlayerDisconnected(String playerId) {}
    default void resetAuthoritativeHistory() {}

    default GameCommand createCommand(String action) {
        return new GameCommand(getLocalPlayerId(), action, 0L, System.currentTimeMillis());
    }

    default boolean isPredictionEnabled() { return false; }
    default void setPredictionEnabled(boolean enabled) {}
}
