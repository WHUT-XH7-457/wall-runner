package com.wallrunner.client.engine;

import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.GameStateCopier;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.event.GameEventBus;
import com.wallrunner.shared.physics.IPhysicsEngine;
import com.wallrunner.shared.physics.PhysicsEngine;
import org.springframework.stereotype.Component;

import static com.wallrunner.shared.constants.GameConstants.GRAVITY;

/**
 * 本地预测器：在隔离的深拷贝上执行输入预测，绝不修改传入的权威状态。
 * 每个实例持有独立物理引擎与事件总线，不使用静态全局引擎。
 */
@Component
public class Predictor implements IPredictor {

    private final IPhysicsEngine physics;

    public Predictor() {
        this(PhysicsEngine.createDefault(new GameEventBus()));
    }

    public Predictor(IPhysicsEngine physics) {
        this.physics = physics;
    }

    /**
     * 兼容旧入口：直接修改传入 state 中的玩家。
     * 新代码应调用三参数克隆重载，传入可变工作副本而非权威快照。
     */
    @Deprecated
    @Override
    public void predict(GameState state, String playerId, String inputType) {
        Player p = state.getPlayers().get(playerId);
        if (p == null) return;
        applyJumpStep(p, inputType);
    }

    @Override
    public GameState predict(GameState current, Player localPlayer, String inputType) {
        GameState predicted = GameStateCopier.deepCopy(current);
        Player p = predicted.getPlayers().get(localPlayer.getId());
        if (p == null) return predicted;
        applyJumpStep(p, inputType);
        return predicted;
    }

    public void applyToWorkingCopy(GameState workingState, String playerId, String inputType) {
        if (workingState == null) return;
        Player p = workingState.getPlayers().get(playerId);
        if (p != null) applyJumpStep(p, inputType);
    }

    private void applyJumpStep(Player player, String inputType) {
        physics.handleInput(player, inputType);
        player.setVy(player.getVy() + GRAVITY);
        player.setY(player.getY() + player.getVy());
    }

    @Override
    public void reconcile(GameState predicted, GameState authoritative) {
        // 由 StateReconciler 按输入序列确认与重放执行完整校正。
    }
}
