package com.wallrunner.client.service;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.GameStateCopier;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.client.engine.ClientPrediction;
import com.wallrunner.client.engine.InputHistory;

/** 以权威快照为基准恢复世界，移除已确认输入，并重放尚未确认的跳跃输入。 */
public class StateReconciler {
    public GameState reconcile(GameState previousLocal,
                               GameState authoritative,
                               String localPlayerId,
                               InputHistory history,
                               boolean predictionEnabled,
                               long acknowledgedSequence,
                               ClientPrediction prediction) {
        if (authoritative == null) return GameStateCopier.deepCopy(previousLocal);
        if (acknowledgedSequence >= 0) {
            history.removeAcknowledgedThrough(acknowledgedSequence);
        } else {
            // 对端未提供确认号时保守清理，避免旧跳跃在每次快照后无限重放。
            history.clear();
        }
        GameState restored = GameStateCopier.deepCopy(authoritative);
        Player previousPlayer = previousLocal != null ? previousLocal.getPlayers().get(localPlayerId) : null;
        Player restoredPlayer = restored.getPlayers().get(localPlayerId);
        if (previousPlayer != null && restoredPlayer != null) {
            if (previousPlayer.getHighScore() > restoredPlayer.getHighScore()) {
                restoredPlayer.setHighScore(previousPlayer.getHighScore());
            }
        }
        if (predictionEnabled) {
            for (GameCommand pending : history.unconfirmed()) {
                if ("jump".equals(pending.action())) {
                    prediction.applyInput(restored, localPlayerId, "jump");
                }
            }
        }
        return restored;
    }
}
