package com.wallrunner.client.settings;

/**
 * 客户端本地设置值对象；不依赖网络连接，可由 SettingsRepository 持久化。
 * 持久化键名与默认值由 SettingsRepository 保持与 3.0.0 Preferences 一致。
 */
public class ClientSettings {
    private String playerName = "玩家";
    private boolean showFps = true;
    private boolean soundEnabled = true;
    private boolean predictionEnabled = true;
    private boolean showNames = true;
    private double timeBonusInterval = 5.0;
    private int timeBonusPoints = 10;
    private double strokeWidth = 0.6;
    private String fillColor = "";
    private String strokeColor = "";
    private boolean autoColor = true;
    private String serverAddress = "localhost";
    private int serverPort = 8080;
    private String theme = "深色";
    private String jumpKeys = "SPACE";

    public String getPlayerName() { return playerName; }
    public void setPlayerName(String v) { playerName = v != null && !v.isBlank() ? v : "玩家"; }
    public boolean isShowFps() { return showFps; }
    public void setShowFps(boolean v) { showFps = v; }
    public boolean isSoundEnabled() { return soundEnabled; }
    public void setSoundEnabled(boolean v) { soundEnabled = v; }
    public boolean isPredictionEnabled() { return predictionEnabled; }
    public void setPredictionEnabled(boolean v) { predictionEnabled = v; }
    public boolean isShowNames() { return showNames; }
    public void setShowNames(boolean v) { showNames = v; }
    public double getTimeBonusInterval() { return timeBonusInterval; }
    public void setTimeBonusInterval(double v) { timeBonusInterval = v > 0 && Double.isFinite(v) ? v : 5.0; }
    public int getTimeBonusPoints() { return timeBonusPoints; }
    public void setTimeBonusPoints(int v) { timeBonusPoints = v >= 0 ? v : 10; }
    public double getStrokeWidth() { return strokeWidth; }
    public void setStrokeWidth(double v) { strokeWidth = v > 0 && Double.isFinite(v) ? v : 0.6; }
    public String getFillColor() { return fillColor; }
    public void setFillColor(String v) { fillColor = v != null ? v : ""; }
    public String getStrokeColor() { return strokeColor; }
    public void setStrokeColor(String v) { strokeColor = v != null ? v : ""; }
    public boolean isAutoColor() { return autoColor; }
    public void setAutoColor(boolean v) { autoColor = v; }
    public String getServerAddress() { return serverAddress; }
    public void setServerAddress(String v) { serverAddress = v != null && !v.isEmpty() ? v : "localhost"; }
    public int getServerPort() { return serverPort; }
    public void setServerPort(int v) { serverPort = v > 0 && v < 65536 ? v : 8080; }
    public String getTheme() { return theme; }
    public void setTheme(String v) { theme = v != null && !v.isEmpty() ? v : "深色"; }
    public String getJumpKeys() { return jumpKeys; }
    public void setJumpKeys(String v) { jumpKeys = v != null && !v.isEmpty() ? v : "SPACE"; }
}
