package com.wallrunner.client.engine;

import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.event.GameEventBus;
import com.wallrunner.shared.physics.IPhysicsEngine;
import com.wallrunner.shared.physics.PhysicsEngine;
import org.springframework.stereotype.Component;

/**
 * 本地物理兼容封装：每实例持有独立 PhysicsEngine，不再委托静态 GamePhysics。
 */
@Component
public class LocalPhysicsEngine implements ILocalPhysicsEngine {
    private final IPhysicsEngine engine;

    public LocalPhysicsEngine() {
        this(PhysicsEngine.createDefault(new GameEventBus()));
    }

    public LocalPhysicsEngine(IPhysicsEngine engine) {
        this.engine = engine;
    }

    @Override public void tick(GameState state) { engine.update(state); }
    @Override public void handleInput(GameState state, String playerId, String inputType) {
        if (state != null && state.getPlayers().get(playerId) != null) {
            engine.handleInput(state.getPlayers().get(playerId), inputType);
        }
    }
    @Override public void handleInput(Player player, String inputType) {
        if (player != null) engine.handleInput(player, inputType);
    }
    @Override public void startGame(GameState state) { engine.startGame(state); }
    @Override public void initState(GameState state) { engine.initState(state); }
    @Override public void initJoiningPlayer(GameState state, Player player) { engine.initJoiningPlayer(state, player); }
    @Override public void respawnPlayer(GameState state, Player player) { engine.respawnPlayer(state, player); }
}
