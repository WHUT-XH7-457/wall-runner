package com.wallrunner.client.engine;

import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;

/** 只操作客户端本地预测工作副本，绝不触碰权威快照。 */
public class ClientPrediction {
    private final Predictor predictor;

    public ClientPrediction(Predictor predictor) {
        this.predictor = predictor;
    }

    public void applyInput(GameState workingState, String localPlayerId, String action) {
        if (workingState == null || localPlayerId == null) return;
        Player local = workingState.getPlayers().get(localPlayerId);
        if (local == null) return;
        if ("jump".equals(action)) {
            predictor.applyToWorkingCopy(workingState, localPlayerId, action);
        } else if ("pause".equals(action)) {
            local.setPaused(true);
        } else if ("resume".equals(action)) {
            local.setPaused(false);
        }
    }

    public GameState predictCopy(GameState authoritativeState, String localPlayerId, String action) {
        Player local = authoritativeState.getPlayers().get(localPlayerId);
        return predictor.predict(authoritativeState, local, action);
    }
}
