package com.wallrunner.client.session;

import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.session.GameSimulation;
import com.wallrunner.shared.snapshot.GameSnapshot;

/** 单人离线权威会话：固定步长推进本地世界，暂停冻结模拟但继续由循环渲染。 */
public class SinglePlayerSession extends AbstractClientGameSession {
    private final GameSimulation simulation;

    public SinglePlayerSession(String localPlayerId, Player template, long seed, boolean timeBonusConfigured) {
        this(localPlayerId, template, seed);
    }

    public SinglePlayerSession(String localPlayerId, Player template, long seed) {
        super(SessionMode.SINGLE, localPlayerId, template, SessionNetworkBridge.noop());
        GameState initial = new GameState();
        Player local = copyTemplate(template, localPlayerId);
        initial.getPlayers().put(local.getId(), local);
        this.simulation = GameSimulation.createSeeded(initial, seed, GameSimulation.CLIENT_FIXED_STEP_SECONDS, true);
        this.snapshot = simulation.getSnapshot();
    }

    public SinglePlayerSession(String localPlayerId, Player template, long seed,
                               double timeBonusInterval, int timeBonusPoints) {
        super(SessionMode.SINGLE, localPlayerId, template, SessionNetworkBridge.noop());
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
        if ("pause".equals(command.action())) {
            status = SessionStatus.PAUSED;
            simulation.pause();
        } else if ("resume".equals(command.action())) {
            status = SessionStatus.RUNNING;
            simulation.resume();
        }
        simulation.trySubmitInput(command.withPlayerId(localPlayerId));
    }

    @Override
    protected void advanceWorldOnTick(double deltaTime) {
        simulation.tick(deltaTime);
    }

    @Override protected GameSnapshot composeSnapshot() { return simulation.getSnapshot(); }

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

    public GameSimulation getSimulation() { return simulation; }
    @Override protected void onClose() { simulation.close(); }
}
