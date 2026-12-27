package com.wallrunner.client.settings;

import com.wallrunner.client.service.*;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.snapshot.GameSnapshot;
import javafx.scene.input.KeyCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.prefs.Preferences;

import static org.junit.jupiter.api.Assertions.*;

class SettingsAndMappingTest {
    private final String rootPath = "wallrunner-test-" + UUID.randomUUID();

    @AfterEach
    void cleanupPrefs() throws Exception {
        Preferences root = Preferences.userRoot();
        if (root.nodeExists(rootPath)) {
            root.node(rootPath).removeNode();
            root.flush();
        }
    }

    @Test
    void repositoryPreservesLegacyKeysDefaultsAndRoundTripsValues() {
        Preferences settingsNode = Preferences.userRoot().node(rootPath + "/s");
        Preferences nameNode = Preferences.userRoot().node(rootPath + "/n");
        PreferencesSettingsRepository repo = new PreferencesSettingsRepository(settingsNode, nameNode);

        ClientSettings defaults = repo.load();
        assertEquals("玩家", defaults.getPlayerName());
        assertTrue(defaults.isShowFps() && defaults.isSoundEnabled() && defaults.isPredictionEnabled() && defaults.isAutoColor());
        assertEquals(5.0, defaults.getTimeBonusInterval());
        assertEquals(10, defaults.getTimeBonusPoints());
        assertEquals("localhost", defaults.getServerAddress());
        assertEquals(8080, defaults.getServerPort());
        assertEquals("SPACE", defaults.getJumpKeys());

        defaults.setPlayerName("测试员");
        defaults.setShowFps(false);
        defaults.setSoundEnabled(false);
        defaults.setPredictionEnabled(false);
        defaults.setTimeBonusInterval(8.5);
        defaults.setTimeBonusPoints(25);
        defaults.setStrokeWidth(1.7);
        defaults.setAutoColor(false);
        defaults.setFillColor("#123456");
        defaults.setStrokeColor("#ABCDEF");
        defaults.setServerAddress("192.168.1.50");
        defaults.setServerPort(19090);
        defaults.setTheme("浅色");
        defaults.setJumpKeys("A,LEFT");
        repo.save(defaults);

        assertEquals("测试员", nameNode.get("wallrunner_name", null));
        assertEquals("A,LEFT", settingsNode.get("jump_keys", null));
        assertEquals(8.5, settingsNode.getDouble("time_bonus_interval", 0), 1e-9);
        assertEquals(1.7, settingsNode.getDouble("stroke_width", 0), 1e-9);

        ClientSettings loaded = new PreferencesSettingsRepository(settingsNode, nameNode).load();
        assertEquals("测试员", loaded.getPlayerName());
        assertFalse(loaded.isShowFps() || loaded.isSoundEnabled() || loaded.isPredictionEnabled());
        assertEquals(25, loaded.getTimeBonusPoints());
        assertEquals("#ABCDEF", loaded.getStrokeColor());
        assertEquals("192.168.1.50", loaded.getServerAddress());
        assertEquals(19090, loaded.getServerPort());
        assertEquals("浅色", loaded.getTheme());

        settingsNode.put("time_bonus_interval", "not-a-number");
        settingsNode.put("fill_color", "invalid-color");
        ClientSettings safe = repo.load();
        assertEquals(5.0, safe.getTimeBonusInterval());
        assertEquals("", safe.getFillColor());
    }

    @Test
    void networkServiceUsesClientSettingsAndNeverTouchesPreferences() throws Exception {
        ClientSettings settings = new ClientSettings();
        settings.setServerAddress("10.0.0.8");
        settings.setServerPort(18080);
        settings.setFillColor("#111111");
        settings.setSoundEnabled(false);
        WebSocketClientService ws = new WebSocketClientService(settings);
        assertEquals("ws://10.0.0.8:18080/ws/game", ws.getServerUrl());
        assertEquals("#111111", ws.getFillColor());
        assertFalse(ws.isSoundEnabled());

        settings.setServerPort(18081);
        settings.setSoundEnabled(true);
        assertEquals(18081, ws.getServerPort());
        assertTrue(ws.isSoundEnabled());
        assertSame(settings, extractField(ws, "settings"));
        ws.destroy();

        for (Class<?> cls : List.of(WebSocketClientService.class,
                com.wallrunner.client.controller.SettingsController.class,
                com.wallrunner.client.controller.GameController.class)) {
            try (InputStream in = cls.getResourceAsStream("/" + cls.getName().replace('.', '/') + ".class")) {
                String constantPool = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
                assertFalse(constantPool.contains("java/util/prefs/Preferences"),
                        cls.getSimpleName() + " 不应直接依赖 Preferences");
            }
        }
    }

    private static Object extractField(Object target, String name) throws Exception {
        var f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    @Test
    void keyActionSpectatorAndLeaderboardHelpersAreDeterministic() {
        assertEquals(Set.of(KeyCode.SPACE), InputKeyMapper.parseKeys("INVALID,,SPACE"));
        assertEquals(Set.of(KeyCode.A, KeyCode.LEFT), InputKeyMapper.parseKeys("A,LEFT,A"));
        assertEquals("A,LEFT", InputKeyMapper.serializeKeys(List.of(KeyCode.A, KeyCode.LEFT)));
        assertEquals("SPACE", InputKeyMapper.serializeKeys(List.of()));

        GameState state = new GameState();
        state.setPhase("menu");
        Player me = new Player("me", "Me");
        Player p1 = new Player("p1", "P1");
        Player p2 = new Player("p2", "P2");
        Player dead = new Player("dead", "Dead");
        dead.setActive(false);
        p1.setScore(50); p2.setScore(90); me.setScore(70);
        state.getPlayers().put("me", me); state.getPlayers().put("p1", p1);
        state.getPlayers().put("p2", p2); state.getPlayers().put("dead", dead);
        GameSnapshot snap = GameSnapshot.from(state, 1);
        assertEquals("start", InputActionMapper.resolvePrimary(snap, "me"));

        state.setPhase("playing");
        snap = GameSnapshot.from(state, 2);
        assertEquals("jump", InputActionMapper.resolvePrimary(snap, "me"));
        me.setPaused(true);
        assertNull(InputActionMapper.resolvePrimary(GameSnapshot.from(state, 3), "me"));
        me.setPaused(false);
        me.setActive(false);
        assertNull(InputActionMapper.resolvePrimary(GameSnapshot.from(state, 4), "me"));

        SpectatorSelector selector = new SpectatorSelector();
        var first = selector.cycle(GameSnapshot.from(state, 5), "me");
        var second = selector.cycle(GameSnapshot.from(state, 5), "me");
        assertNotEquals(first.id(), second.id(), "旁观循环在两个候选间切换");
        selector.reset();
        assertNull(selector.targetId());

        var rows = new LeaderboardPresenter().buildRows(GameSnapshot.from(state, 6), "me", false, System.currentTimeMillis());
        assertEquals(4, rows.size());
        assertEquals("p2", rows.get(0).playerId(), "按分数降序");
        assertTrue(new LeaderboardPresenter().buildRows(GameSnapshot.from(state, 6), "me", true, 1L).isEmpty());
    }
}
