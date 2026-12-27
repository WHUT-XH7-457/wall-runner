package com.wallrunner.client.settings;

import com.wallrunner.client.controller.SettingsController;
import com.wallrunner.client.service.StateManager;

import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

/**
 * Java Preferences 持久化，保留 3.0.0 的节点、键名与默认值：
 * - 玩家名沿用 StateManager 包的节点与 "wallrunner_name" 键；
 * - 其余键沿用 SettingsController 包节点；
 * - 新增显式持久化 sound/showFps/prediction（默认值与 3.0.0 一致）。
 */
public class PreferencesSettingsRepository implements SettingsRepository {

    private final Preferences settingsNode;
    private final Preferences nameNode;

    public PreferencesSettingsRepository() {
        this(Preferences.userNodeForPackage(SettingsController.class),
                Preferences.userNodeForPackage(StateManager.class));
    }

    public PreferencesSettingsRepository(Preferences settingsNode, Preferences nameNode) {
        this.settingsNode = settingsNode;
        this.nameNode = nameNode;
    }

    @Override
    public ClientSettings load() {
        ClientSettings s = new ClientSettings();
        s.setPlayerName(nameNode.get("wallrunner_name", "玩家"));
        s.setShowFps(safeBool(settingsNode, "show_fps", true));
        s.setSoundEnabled(safeBool(settingsNode, "sound_enabled", true));
        s.setPredictionEnabled(safeBool(settingsNode, "prediction_enabled", true));
        s.setTimeBonusInterval(safeDouble(settingsNode, "time_bonus_interval", 5.0));
        s.setTimeBonusPoints(safeInt(settingsNode, "time_bonus_points", 10));
        s.setStrokeWidth(safeDouble(settingsNode, "stroke_width", 0.6));
        s.setAutoColor(safeBool(settingsNode, "auto_color", true));
        s.setFillColor(settingsNode.get("fill_color", ""));
        s.setStrokeColor(settingsNode.get("stroke_color", ""));
        s.setServerAddress(settingsNode.get("server_address", "localhost"));
        s.setServerPort(safeInt(settingsNode, "server_port", 8080));
        s.setTheme(settingsNode.get("theme", "深色"));
        s.setJumpKeys(settingsNode.get("jump_keys", "SPACE"));
        if (!isValidHexOrEmpty(s.getFillColor()) || !isValidHexOrEmpty(s.getStrokeColor())) {
            s.setFillColor("");
            s.setStrokeColor("");
        }
        return s;
    }

    @Override
    public void save(ClientSettings s) {
        if (s == null) return;
        nameNode.put("wallrunner_name", s.getPlayerName());
        settingsNode.putBoolean("show_fps", s.isShowFps());
        settingsNode.putBoolean("sound_enabled", s.isSoundEnabled());
        settingsNode.putBoolean("prediction_enabled", s.isPredictionEnabled());
        settingsNode.putDouble("time_bonus_interval", s.getTimeBonusInterval());
        settingsNode.putInt("time_bonus_points", s.getTimeBonusPoints());
        settingsNode.putDouble("stroke_width", s.getStrokeWidth());
        settingsNode.putBoolean("auto_color", s.isAutoColor());
        settingsNode.put("fill_color", s.getFillColor());
        settingsNode.put("stroke_color", s.getStrokeColor());
        settingsNode.put("server_address", s.getServerAddress());
        settingsNode.putInt("server_port", s.getServerPort());
        settingsNode.put("theme", s.getTheme());
        settingsNode.put("jump_keys", s.getJumpKeys());
    }

    public void flush() throws BackingStoreException {
        settingsNode.flush();
        nameNode.flush();
    }

    private static boolean isValidHexOrEmpty(String s) {
        return s != null && (s.isEmpty() || s.matches("#[0-9A-Fa-f]{6}"));
    }

    private static boolean safeBool(Preferences p, String key, boolean def) {
        try { return p.getBoolean(key, def); } catch (Exception e) { return def; }
    }

    private static double safeDouble(Preferences p, String key, double def) {
        try { return p.getDouble(key, def); } catch (Exception e) { return def; }
    }

    private static int safeInt(Preferences p, String key, int def) {
        try { return p.getInt(key, def); } catch (Exception e) { return def; }
    }
}
