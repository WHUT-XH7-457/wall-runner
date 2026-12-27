package com.wallrunner.client.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wallrunner.shared.entity.Collectible;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Obstacle;
import com.wallrunner.shared.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PredictorIsolationTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void predictedStateDoesNotShareMutableEntitiesAndPreservesEveryField() throws Exception {
        GameState original = populatedState();
        String beforeJson = mapper.writeValueAsString(original);
        Player local = original.getPlayers().get("local");

        GameState predicted = new Predictor().predict(original, local, "jump");

        assertEquals(beforeJson, mapper.writeValueAsString(original), "权威输入状态不得被预测修改");
        assertNotSame(original.getPlayers(), predicted.getPlayers());
        assertNotSame(original.getObstacles(), predicted.getObstacles());
        assertNotSame(original.getCollectibles(), predicted.getCollectibles());
        assertNotSame(original.getActiveEffects(), predicted.getActiveEffects());
        assertNotSame(local, predicted.getPlayers().get("local"));

        assertEquals(original.getNextSpawnCameraY(), predicted.getNextSpawnCameraY());
        assertEquals(original.getTimeBonusInterval(), predicted.getTimeBonusInterval());
        assertEquals(original.getTimeBonusPoints(), predicted.getTimeBonusPoints());
        assertEquals(original.getTimeBonusAccumulator(), predicted.getTimeBonusAccumulator());
        assertEquals(original.getActiveEffects(), predicted.getActiveEffects());
        assertEquals(original.getDifficultyLevel(), predicted.getDifficultyLevel());
        assertEquals(original.getDifficultyAccumulator(), predicted.getDifficultyAccumulator());
        assertEquals(original.getNextCollectibleSpawnY(), predicted.getNextCollectibleSpawnY());

        Player expectedLocal = mapper.readValue(mapper.writeValueAsString(local), Player.class);
        Player actualLocal = predicted.getPlayers().get("local");
        assertEquals(expectedLocal.getWidth(), actualLocal.getWidth());
        assertEquals(expectedLocal.getHeight(), actualLocal.getHeight());
        assertEquals(expectedLocal.getOfflinePreservedScore(), actualLocal.getOfflinePreservedScore());
        assertEquals(expectedLocal.isPingAcknowledged(), actualLocal.isPingAcknowledged());
        assertEquals(expectedLocal.getOfflineTime(), actualLocal.getOfflineTime());
        assertEquals(expectedLocal.getSkills(), actualLocal.getSkills());
        assertEquals(expectedLocal.getEffects(), actualLocal.getEffects());

        predicted.getObstacles().get(0).setY(99999);
        predicted.getCollectibles().get(0).setX(88888);
        actualLocal.getEffects().add("new-effect");
        actualLocal.getSkills().add("new-skill");
        predicted.getActiveEffects().add("screen-shake");
        assertEquals(77, original.getObstacles().get(0).getY());
        assertEquals(12, original.getCollectibles().get(0).getX());
        assertEquals(List.of("shield"), original.getPlayers().get("local").getEffects());
        assertEquals(List.of("dash"), original.getPlayers().get("local").getSkills());
        assertEquals(List.of("initial"), original.getActiveEffects());
    }

    private GameState populatedState() {
        GameState s = new GameState();
        Player p = new Player("local", "Local");
        p.setX(123); p.setY(456); p.setVy(-7); p.setSide("right");
        p.setWidth(41); p.setHeight(43);
        p.setOfflinePreservedScore(321);
        p.setPingAcknowledged(false);
        p.setOfflineTime(123456789L);
        p.setEffects(new ArrayList<>(List.of("shield")));
        p.setSkills(new ArrayList<>(List.of("dash")));
        s.setPlayers(new HashMap<>(java.util.Map.of("local", p)));
        Obstacle o = new Obstacle();
        o.setId("obs-1"); o.setX(80); o.setY(77); o.setWidth(50); o.setHeight(22); o.setType("floating"); o.setBehavior("oscillate");
        s.setObstacles(new ArrayList<>(List.of(o)));
        Collectible c = new Collectible();
        c.setId("col-1"); c.setX(12); c.setY(34); c.setType("A"); c.setValue(25); c.setGlowIntensity(0.75); c.setEffectOnCollect("rainbow_sparkle");
        s.setCollectibles(new ArrayList<>(List.of(c)));
        s.setActiveEffects(new ArrayList<>(List.of("initial")));
        s.setPhase("playing");
        s.setFrames(42);
        s.setCameraY(-300); s.setCameraTargetY(-310); s.setNextSpawnCameraY(-480);
        s.setTimeBonusInterval(7.5); s.setTimeBonusPoints(15); s.setTimeBonusAccumulator(2.25);
        s.setDifficultyLevel(4); s.setDifficultyAccumulator(1.25); s.setNextCollectibleSpawnY(-900);
        return s;
    }
}
