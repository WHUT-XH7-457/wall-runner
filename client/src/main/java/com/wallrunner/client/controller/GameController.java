package com.wallrunner.client.controller;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.prefs.Preferences;

import com.wallrunner.client.ClientApplication;
import com.wallrunner.client.engine.ILocalPhysicsEngine;
import com.wallrunner.client.engine.IPredictor;
import com.wallrunner.client.service.IGameLoop;
import com.wallrunner.client.service.IInputHandler;
import com.wallrunner.client.service.IRenderer;
import com.wallrunner.client.service.IStateManager;
import com.wallrunner.client.service.IWebSocketClient;
import com.wallrunner.client.service.LeaderboardPresenter;
import com.wallrunner.client.service.SpectatorSelector;
import com.wallrunner.client.service.WebSocketClientService;
import com.wallrunner.client.session.ClientGameSession;
import com.wallrunner.client.session.GameSessionFactory;
import com.wallrunner.client.session.SessionMode;
import com.wallrunner.client.settings.ClientSettings;
import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.snapshot.GameSnapshot;
import com.wallrunner.shared.snapshot.PlayerSnapshot;

import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

/**
 * 游戏场景 UI 控制器：只负责 FXML 绑定、输入转发和快照展示。
 * 模式、模拟状态、输入预测、校正、插值与网络生命周期均归当前实例的 GameSession 所有。
 */
@Component
@Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
public class GameController implements AutoCloseable {

    /** 保留枚举类型供旧代码源码兼容；应用内部使用 SessionMode。 */
    public enum Mode { SINGLE, DEDICATED, RELAY_HOST, RELAY_GUEST }

    private static final AtomicReference<Mode> LEGACY_MODE = new AtomicReference<>(Mode.SINGLE);

    @Deprecated
    public static void setMode(Mode mode) {
        LEGACY_MODE.set(mode != null ? mode : Mode.SINGLE);
    }

    static Mode consumeLegacyMode() {
        return LEGACY_MODE.getAndSet(Mode.SINGLE);
    }

    public static SessionMode toSessionMode(Mode mode) {
        return switch (mode != null ? mode : Mode.SINGLE) {
            case SINGLE -> SessionMode.SINGLE;
            case DEDICATED -> SessionMode.DEDICATED;
            case RELAY_HOST -> SessionMode.RELAY_HOST;
            case RELAY_GUEST -> SessionMode.RELAY_GUEST;
        };
    }

    @FXML private Canvas gameCanvas;
    @FXML private Button btnPause;
    @FXML private Button btnSettings;
    @FXML private Button btnHome;
    @FXML private Button btnResumeGame;
    @FXML private Button btnRespawn;
    @FXML private Label pauseTitle;
    @FXML private Label pauseHint;
    @FXML private Label toolbarInfo;
    @FXML private Label connStatus;
    @FXML private Label roomIdDisplay;
    @FXML private Label hint;
    @FXML private VBox pauseOverlay;
    @FXML private VBox gameOverOverlay;
    @FXML private Label finalScoreLabel;
    @FXML private VBox lbList;
    @FXML private HBox statusBar;
    @FXML private VBox settingsOverlay;
    @FXML private VBox leaderboard;
    @FXML private HBox bottomHintBox;
    @FXML private Label bottomDeathHint;
    @FXML private Button bottomRespawnBtn;

    private final IWebSocketClient ws;
    private final IRenderer renderer;
    private final IInputHandler input;
    private final IGameLoop loop;
    private final GameSessionFactory sessionFactory;
    private final ClientSettings settings;

    private SessionMode sessionMode = SessionMode.SINGLE;
    private boolean explicitMode;
    private ClientGameSession session;
    private boolean paused;
    private boolean initialized;
    private boolean closed;
    private boolean gameOverDismissed;
    private final SpectatorSelector spectatorSelector = new SpectatorSelector();
    private final LeaderboardPresenter leaderboardPresenter = new LeaderboardPresenter();

    @Autowired
    public GameController(IWebSocketClient ws, IRenderer renderer, IInputHandler input,
                          IGameLoop loop, GameSessionFactory sessionFactory, ClientSettings settings) {
        this.ws = ws;
        this.renderer = renderer;
        this.input = input;
        this.loop = loop;
        this.sessionFactory = sessionFactory;
        this.settings = settings;
    }

    /** 兼容旧的 7 参数直接实例化调用。 */
    public GameController(IWebSocketClient ws, IStateManager sm, IRenderer renderer,
                          IInputHandler input, IGameLoop loop,
                          ILocalPhysicsEngine physics, IPredictor predictor) {
        this(ws, renderer, input, loop, new GameSessionFactory(ws, new ClientSettings()), new ClientSettings());
    }

    public void setSessionMode(SessionMode mode) {
        this.sessionMode = mode != null ? mode : SessionMode.SINGLE;
        this.explicitMode = true;
    }

    public ClientGameSession getSession() {
        return session;
    }

    private String localId() {
        return session != null ? session.getLocalPlayerId() : smFallbackLocalId();
    }

    private String smFallbackLocalId() {
        String myId = ws.getMyId();
        return myId != null && !myId.isEmpty() ? myId : ws.getClientId();
    }

    private boolean isHost() { return sessionMode == SessionMode.RELAY_HOST; }
    private boolean isOffline() { return sessionMode == SessionMode.SINGLE; }

    @FXML
    private void initialize() {
        if (!explicitMode) sessionMode = toSessionMode(consumeLegacyMode());
        renderer.bindCanvas(gameCanvas);
        disableButtonFocus();
        focusCanvas();

        session = sessionFactory.create(sessionMode);
        session.start();
        bindNetworkCallbacks();

        if (gameCanvas != null) {
            gameCanvas.addEventHandler(MouseEvent.MOUSE_CLICKED, e -> {
                if (!initialized || closed) return;
                input.onCanvasClick();
                gameCanvas.requestFocus();
            });
        }
        initConnStatus();
        initRoomDisplay();
        initLeaderboard();
        initDeathOverlay();
    }

    private void bindNetworkCallbacks() {
        if (ws instanceof WebSocketClientService concrete) {
            ws.setOnStateReceived(null);
            concrete.setOnStateEnvelope(env -> session.offerAuthoritativeState(env.state(), env.tick(), env.inputAcks()));
        } else {
            ws.setOnStateReceived(remote -> {
                long tick = System.nanoTime();
                session.offerAuthoritativeState(remote, tick, Map.of());
            });
        }
        ws.setOnMessage(this::onMessage);
    }

    private void initDeathOverlay() {
        if (bottomRespawnBtn != null) bottomRespawnBtn.setOnAction(e -> onRestart());
    }

    public void onSceneReady(Scene scene) {
        if (initialized || closed) return;
        initialized = true;
        input.attach(scene);
        input.setOnAction(this::onAction);
        input.setOnSystem(this::onSystem);
        reloadKeys();
        loop.setStepCallbacks(() -> session.tick(1.0 / 120.0), this::renderFrame);
        loop.start();
        focusCanvas();
    }

    private void renderFrame() {
        if (closed || session == null || gameCanvas == null) return;
        GameSnapshot state = session.getSnapshot();
        String lid = localId();
        double camY = spectatorSelector.resolveCameraY(state, lid);
        renderer.render(state, sessionMode.rendererKey(), camY, ws.isShowFps(), lid);
        updateLeaderboard(state);
        updateLifecycleOverlays(state);

        if (spectatorSelector.targetId() != null) {
            PlayerSnapshot target = state.players().get(spectatorSelector.targetId());
            if (target != null) setHintText("旁观模式: 跟随 " + target.name() + " (按跳跃切换)");
        }
    }

    private void updateLifecycleOverlays(GameSnapshot state) {
        PlayerSnapshot me = state.players().get(localId());
        if ("gameover".equals(state.phase())) {
            if (!gameOverDismissed) {
                if (finalScoreLabel != null) {
                    int score = me != null ? me.score() : 0;
                    int high = me != null ? me.highScore() : 0;
                    finalScoreLabel.setText("最终得分: " + score + (high > 0 ? " (最高分: " + high + ")" : ""));
                }
                if (gameOverOverlay != null) {
                    gameOverOverlay.setVisible(true);
                    gameOverOverlay.setManaged(true);
                }
            }
            return;
        }
        gameOverDismissed = false;
        if (gameOverOverlay != null) {
            gameOverOverlay.setVisible(false);
            gameOverOverlay.setManaged(false);
        }
        if (me != null && !me.active() && "playing".equals(state.phase())) showDeathUI(state);
        else hideDeathUI();
    }

    private void onAction(String action) {
        if (paused || closed || session == null || !"action".equals(action)) return;
        GameSnapshot state = session.getSnapshot();
        String lid = localId();
        PlayerSnapshot me = state.players().get(lid);
        String phase = state.phase();

        if ("playing".equals(phase) && me != null && !me.active()) {
            PlayerSnapshot target = spectatorSelector.cycle(state, lid);
            showHint(target != null ? "旁观视角: " + target.name() : "无其他存活玩家可旁观");
            return;
        }
        String commandAction;
        if ("menu".equals(phase) || "gameover".equals(phase)) {
            commandAction = "start";
            gameOverDismissed = true;
            hideOverlays();
        } else if (me == null || !me.paused()) {
            commandAction = "jump";
            if ((isOffline() || isHost() || session.isPredictionEnabled()) && me != null) {
                renderer.spawnJumpParticles(me.x(), me.y(), me.side(), me.width(), me.height());
            }
        } else {
            return;
        }
        session.submitInput(session.createCommand(commandAction));
    }

    private void onSystem(String cmd) {
        switch (cmd) {
            case "toggle_pause" -> onTogglePause();
            case "close_settings" -> onCloseSettings();
            default -> { }
        }
    }

    private void onMessage(Map<String, Object> msg) {
        Object rawType = msg.get("type");
        if (!(rawType instanceof String type) || session == null) return;
        switch (type) {
            case "mode_confirmed" -> onModeConfirmed(msg);
            case "room_created" -> onRoomCreated(msg);
            case "joined_room" -> onJoinedRoom(msg);
            case "player_joined" -> onPlayerJoined(msg);
            case "player_left" -> {
                if (msg.get("playerId") instanceof String pid) session.offerPlayerDisconnected(pid);
            }
            case "error" -> showHint("错误: " + msg.get("message"));
            case "room_closed" -> {
                session.resetAuthoritativeHistory();
                showHint("房间已关闭");
                setConnStatus("● 未连接", false);
            }
            case "input" -> onRelayInput(msg);
            default -> { }
        }
    }

    private void onModeConfirmed(Map<String, Object> msg) {
        if (msg.get("playerId") instanceof String pid) {
            ws.setMyId(pid);
            session.confirmPlayerId(pid);
        }
        session.resetAuthoritativeHistory();
        applyReplyColors(msg);
        setConnStatus("● 已连接", true);
    }

    private void onRoomCreated(Map<String, Object> msg) {
        String rid = msg.get("roomId") instanceof String r ? r : null;
        String pid = msg.get("playerId") instanceof String p ? p : ws.getClientId();
        ws.setMyId(pid);
        if (rid != null) ws.setCurrentRoomId(rid);
        session.confirmPlayerId(pid);
        applyReplyColors(msg);
        if (rid != null) Platform.runLater(() -> updateRoomDisplay(rid));
        setConnStatus("● 已连接", true);
    }

    private void onJoinedRoom(Map<String, Object> msg) {
        String rid = msg.get("roomId") instanceof String r ? r : null;
        String pid = msg.get("playerId") instanceof String p ? p : ws.getClientId();
        ws.setMyId(pid);
        if (rid != null) ws.setCurrentRoomId(rid);
        session.resetAuthoritativeHistory();
        session.confirmPlayerId(pid);
        applyReplyColors(msg);
        Platform.runLater(() -> {
            if (rid != null && roomIdDisplay != null) roomIdDisplay.setText("房间: " + rid);
        });
        setConnStatus("● 已连接", true);
    }

    private void applyReplyColors(Map<String, Object> msg) {
        if (msg.get("fillColor") instanceof String fill && !fill.isEmpty()) {
            ws.setFillColor(fill);
            if (msg.get("strokeColor") instanceof String stroke) ws.setStrokeColor(stroke);
        }
    }

    private void onPlayerJoined(Map<String, Object> msg) {
        String name = msg.get("name") instanceof String s ? s : "玩家";
        String pid = msg.get("playerId") instanceof String s ? s : null;
        showHint(name + " 加入了房间");
        if (pid == null || session == null) return;
        Player joiner = new Player(pid, name);
        if (msg.get("fillColor") instanceof String fill && !fill.isEmpty()) {
            joiner.setFillColor(fill);
            if (msg.get("strokeColor") instanceof String stroke) joiner.setStrokeColor(stroke);
        }
        session.offerPlayerJoined(joiner);
    }

    private void onRelayInput(Map<String, Object> msg) {
        if (!isHost() || !(msg.get("playerId") instanceof String pid) || !(msg.get("action") instanceof String action)) return;
        long seq = msg.get("sequence") instanceof Number n ? n.longValue() : 0L;
        session.offerRelayInput(new GameCommand(pid, action, Math.max(0L, seq), System.currentTimeMillis()));
    }

    @FXML
    private void onTogglePause() {
        if (closed || session == null) return;
        GameSnapshot s = session.getSnapshot();
        if (!"playing".equals(s.phase()) && !paused) return;
        paused = !paused;
        if (pauseOverlay != null) {
            pauseOverlay.setVisible(paused);
            pauseOverlay.setManaged(paused);
        }
        PlayerSnapshot me = s.players().get(localId());
        boolean isDead = me != null && !me.active();
        if (isDead) {
            if (pauseTitle != null) pauseTitle.setText("你已死亡");
            if (pauseHint != null) pauseHint.setText("按暂停键可以重生或退出");
            if (btnResumeGame != null) { btnResumeGame.setVisible(false); btnResumeGame.setManaged(false); }
            if (btnRespawn != null) { btnRespawn.setVisible(true); btnRespawn.setManaged(true); }
        } else {
            if (pauseTitle != null) pauseTitle.setText("游戏暂停");
            if (pauseHint != null) pauseHint.setText("按 ESC 恢复游戏");
            if (btnResumeGame != null) { btnResumeGame.setVisible(true); btnResumeGame.setManaged(true); }
            if (btnRespawn != null) { btnRespawn.setVisible(false); btnRespawn.setManaged(false); }
        }
        if (hint != null) hint.setText(paused ? "游戏已暂停（按 ESC 恢复）" : "按跳跃键 / 点击屏幕 / 触摸 来跳跃");
        session.submitInput(session.createCommand(paused ? "pause" : "resume"));
    }

    @FXML
    private void onOpenSettings() {
        if (closed) return;
        if (isPlaying() && !paused) onTogglePause();
        input.setSettingsOpen(true);
        if (settingsOverlay != null && settingsOverlay.getChildren().isEmpty()) {
            try {
                FXMLLoader loader = new FXMLLoader(getClass().getResource("/com/wallrunner/client/view/settings.fxml"));
                loader.setControllerFactory(ClientApplication.getContext()::getBean);
                Parent root = loader.load();
                SettingsController sc = loader.getController();
                sc.setOnClose(this::onCloseSettings);
                settingsOverlay.getChildren().add(root);
            } catch (Exception e) {
                input.setSettingsOpen(false);
                showHint("设置面板加载失败");
                return;
            }
        }
        if (settingsOverlay != null) {
            settingsOverlay.setVisible(true);
            settingsOverlay.setManaged(true);
        }
    }

    private void onCloseSettings() {
        if (settingsOverlay != null) {
            settingsOverlay.setVisible(false);
            settingsOverlay.setManaged(false);
        }
        input.setSettingsOpen(false);
        reloadKeys();
        if (paused && isPlaying()) onTogglePause();
    }

    @FXML
    private void onReturnToMenu() {
        javafx.scene.control.Alert confirm = new javafx.scene.control.Alert(
                javafx.scene.control.Alert.AlertType.CONFIRMATION);
        confirm.setTitle("确认返回");
        confirm.setHeaderText(null);
        confirm.setContentText("确定要返回主菜单吗？当前游戏进度将丢失。");
        confirm.getButtonTypes().setAll(javafx.scene.control.ButtonType.YES, javafx.scene.control.ButtonType.NO);
        confirm.showAndWait().ifPresent(response -> {
            if (response == javafx.scene.control.ButtonType.YES) {
                loop.stop();
                if (!isOffline()) ws.sendDisconnect();
                close();
                ClientApplication.switchScene("/com/wallrunner/client/view/menu.fxml");
            }
        });
    }

    @FXML
    private void onRestart() {
        if (closed || session == null) return;
        paused = false;
        if (pauseOverlay != null) { pauseOverlay.setVisible(false); pauseOverlay.setManaged(false); }
        gameOverDismissed = true;
        if (gameOverOverlay != null) { gameOverOverlay.setVisible(false); gameOverOverlay.setManaged(false); }
        spectatorSelector.reset();
        hideDeathUI();
        session.submitInput(session.createCommand("respawn"));
        loop.start();
        focusCanvas();
    }

    private void disableButtonFocus() {
        if (btnPause != null) btnPause.setFocusTraversable(false);
        if (btnSettings != null) btnSettings.setFocusTraversable(false);
        if (btnHome != null) btnHome.setFocusTraversable(false);
    }

    private void focusCanvas() {
        Platform.runLater(() -> {
            if (!closed && gameCanvas != null) {
                gameCanvas.setFocusTraversable(true);
                gameCanvas.requestFocus();
            }
        });
    }

    private void initConnStatus() {
        switch (sessionMode) {
            case SINGLE -> setConnStatus("本地游戏", false);
            case DEDICATED -> setConnStatus(ws.isConnected() ? "● 已连接" : "● 未连接", ws.isConnected());
            case RELAY_HOST, RELAY_GUEST -> setConnStatus(ws.isConnected() ? "● 已连接" : "● 连接中...", ws.isConnected());
        }
    }

    private void initRoomDisplay() {
        String rid = ws.getCurrentRoomId();
        if (rid != null && !rid.isEmpty()) updateRoomDisplay(rid);
    }

    private void updateRoomDisplay(String rid) {
        if (roomIdDisplay == null) return;
        roomIdDisplay.setText("房间: " + rid + (isHost() ? "  (点击复制)" : ""));
        if (isHost()) {
            roomIdDisplay.setOnMouseClicked(e -> {
                javafx.scene.input.Clipboard cb = javafx.scene.input.Clipboard.getSystemClipboard();
                javafx.scene.input.ClipboardContent cc = new javafx.scene.input.ClipboardContent();
                cc.putString(rid);
                cb.setContent(cc);
                showHint("房间码已复制: " + rid);
            });
        }
    }

    private void initLeaderboard() {
        if (leaderboard == null) return;
        boolean visible = !isOffline();
        leaderboard.setVisible(visible);
        leaderboard.setManaged(visible);
    }

    private void reloadKeys() {
        Preferences prefs = Preferences.userNodeForPackage(SettingsController.class);
        input.setJumpKeys(parseJumpKeys(prefs.get("jump_keys", settings.getJumpKeys())));
    }

    static Set<KeyCode> parseJumpKeys(String value) {
        Set<KeyCode> keys = new LinkedHashSet<>();
        if (value != null) {
            for (String k : value.split(",")) {
                try { keys.add(KeyCode.valueOf(k.trim())); } catch (IllegalArgumentException ignored) { }
            }
        }
        if (keys.isEmpty()) keys.add(KeyCode.SPACE);
        return keys;
    }

    private void hideOverlays() {
        Platform.runLater(() -> {
            if (pauseOverlay != null) { pauseOverlay.setVisible(false); pauseOverlay.setManaged(false); }
            if (gameOverOverlay != null) { gameOverOverlay.setVisible(false); gameOverOverlay.setManaged(false); }
        });
    }

    private void updateLeaderboard(GameSnapshot state) {
        if (lbList == null) return;
        var rows = leaderboardPresenter.buildRows(state, localId(), isOffline(), System.currentTimeMillis());
        leaderboard.setVisible(!rows.isEmpty());
        leaderboard.setManaged(!rows.isEmpty());
        lbList.getChildren().clear();
        for (var row : rows) {
            Label label = new Label(row.text());
            label.setStyle(row.style());
            lbList.getChildren().add(label);
        }
    }

    private void showDeathUI(GameSnapshot state) {
        PlayerSnapshot me = state.players().get(localId());
        if (me == null) return;
        if (finalScoreLabel != null) {
            finalScoreLabel.setText("你已死亡! 得分: " + me.score() + (me.highScore() > 0 && me.score() < me.highScore()
                    ? " (最高: " + me.highScore() + ")" : ""));
        }
        if (bottomDeathHint != null) { bottomDeathHint.setText("按暂停键可以重生或退出"); bottomDeathHint.setVisible(true); }
        if (bottomRespawnBtn != null) { bottomRespawnBtn.setVisible(true); bottomRespawnBtn.setManaged(true); }
        if (bottomHintBox != null) { bottomHintBox.setVisible(true); bottomHintBox.setManaged(true); }
    }

    private void hideDeathUI() {
        if (bottomDeathHint != null) bottomDeathHint.setVisible(false);
        if (bottomRespawnBtn != null) { bottomRespawnBtn.setVisible(false); bottomRespawnBtn.setManaged(false); }
        if (bottomHintBox != null) { bottomHintBox.setVisible(false); bottomHintBox.setManaged(false); }
    }

    private boolean isPlaying() {
        return session != null && "playing".equals(session.getSnapshot().phase());
    }

    private void setConnStatus(String text, boolean ok) {
        if (connStatus == null) return;
        Platform.runLater(() -> {
            if (closed) return;
            connStatus.setText(text);
            connStatus.setStyle("-fx-text-fill: " + (ok ? "#4ecca3" : "#ff6b6b") + ";");
        });
    }

    private void showHint(String text) {
        Platform.runLater(() -> setHintText(text));
    }

    private void setHintText(String text) {
        if (!closed && hint != null) hint.setText(text);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        loop.stop();
        if (session != null) session.close();
        input.setOnAction(null);
        input.setOnSystem(null);
        input.detach();
        if (input instanceof com.wallrunner.client.service.InputService concreteInput) concreteInput.clearCallbacks();
        ws.setOnMessage(null);
        ws.setOnStateReceived(null);
        if (ws instanceof WebSocketClientService concrete) concrete.setOnStateEnvelope(null);
        if (renderer instanceof com.wallrunner.client.service.Renderer concreteRenderer) concreteRenderer.clearEffects();
    }
}
