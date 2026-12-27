package com.wallrunner.client.session;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.GameStateCopier;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.physics.IPhysicsEngine;
import com.wallrunner.shared.session.GameSimulation;
import com.wallrunner.shared.snapshot.GameSnapshot;

import java.util.Map;

/** Relay 房主会话：房主是权威模拟端，访客输入经队列进入模拟，每 tick 发布快照。 */
public class RelayHostSession extends AbstractClientGameSession {
    private final GameSimulation simulation;

    public RelayHostSession(String localPlayerId, Player template, long seed,
                            double timeBonusInterval, int timeBonusPoints, SessionNetworkBridge bridge) {
        super(SessionMode.RELAY_HOST, localPlayerId, template, bridge);
        GameState initial = new GameState();
        initial.setTimeBonusInterval(timeBonusInterval);
        initial.setTimeBonusPoints(timeBonusPoints);
        Player local = copyTemplate(template, localPlayerId);
        initial.getPlayers().put(local.getId(), local);
        this.simulation = GameSimulation.createSeeded(initial, seed, GameSimulation.CLIENT_FIXED_STEP_SECONDS, true);
        this.snapshot = simulation.getSnapshot();
    }

    @Override public boolean isAuthoritative() { return true; }
    @Override protected void onStart() { simulation.start(); }

    @Override
    protected void handleLocalInput(GameCommand command) {
        simulation.trySubmitInput(command.withPlayerId(localPlayerId));
    }

    @Override
    public void offerRelayInput(GameCommand command) {
        if (command == null || status == SessionStatus.CLOSED) return;
        simulation.trySubmitInput(command);
    }

    @Override
    public void offerPlayerJoined(Player player) {
        if (player == null || player.getId() == null || status == SessionStatus.CLOSED) return;
        Player incoming = GameStateCopier.copyPlayer(player);
        IPhysicsEngine physics = simulation.getPhysicsEngine();
        simulation.submitTask(world -> {
            Player existing = world.getPlayers().get(incoming.getId());
            if (existing == null) {
                if (!world.getPlayers().values().isEmpty()) {
                    physics.initJoiningPlayer(world, incoming);
                }
                world.getPlayers().put(incoming.getId(), incoming);
            } else if (existing.isDisconnected()) {
                existing.setDisconnected(false);
                existing.setPaused(false);
                existing.setOfflineTime(0);
                physics.initJoiningPlayer(world, existing);
            }
        });
    }

    @Override
    public void offerPlayerDisconnected(String playerId) {
        if (playerId == null || status == SessionStatus.CLOSED) return;
        simulation.submitTask(world -> {
            Player p = world.getPlayers().get(playerId);
            if (p != null) {
                p.setDisconnected(true);
                p.setPaused(true);
                p.setOfflineTime(System.currentTimeMillis());
            }
        });
    }

    @Override
    protected void onLocalPlayerIdChanged(String oldId, String newId) {
        simulation.submitTask(world -> {
            Player p = world.getPlayers().remove(oldId);
            if (p != null) {
                p.setId(newId);
                world.getPlayers().put(newId, p);
            }
        });
    }

    @Override
    protected void advanceWorldOnTick(double deltaTime) {
        simulation.tick(deltaTime);
        GameSnapshot current = simulation.getSnapshot();
        Map<String, Long> acks = simulation.getInputAcks();
        bridge.sendState(current, acks);
    }

    @Override protected GameSnapshot composeSnapshot() { return simulation.getSnapshot(); }
    public GameSimulation getSimulation() { return simulation; }
    @Override protected void onClose() { simulation.close(); }
}
