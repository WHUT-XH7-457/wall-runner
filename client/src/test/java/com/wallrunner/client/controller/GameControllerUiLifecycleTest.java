package com.wallrunner.client.controller;

import com.wallrunner.client.service.*;
import com.wallrunner.client.session.*;
import com.wallrunner.client.settings.ClientSettings;
import com.wallrunner.client.settings.SettingsRepository;
import com.wallrunner.shared.entity.GameState;
import com.wallrunner.shared.entity.Player;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class GameControllerUiLifecycleTest {

    @BeforeAll
    static void toolkit() {
        try { Platform.startup(() -> {}); } catch (IllegalStateException alreadyStarted) { }
        Platform.setImplicitExit(false);
    }

    @Test
    void singlePlayerRealLoopJumpPauseF11AndExitAreCleanAcrossRepeatedEntries() throws Exception {
        List<ClientGameSession> allSessions = new ArrayList<>();
        for (int round = 0; round < 3; round++) {
            FakeWs ws = new FakeWs();
            ClientSettings settings = new ClientSettings();
            GameLoopService[] loopRef = new GameLoopService[1];
            List<ClientGameSession> created = new ArrayList<>();
            GameSessionFactory factory = new GameSessionFactory(ws, settings) {
                @Override public ClientGameSession create(SessionMode mode) {
                    ClientGameSession s = GameSessionFactory.createDetached(mode, "net-local",
                            new Player("net-local", "玩家"), SessionNetworkBridge.noop(), true);
                    created.add(s);
                    return s;
                }
            };
            AtomicInteger f11 = new AtomicInteger();
            Scene[] sceneRef = new Scene[1];
            GameController[] holder = new GameController[1];

            runOnFx(() -> {
                GameLoopService loop = new GameLoopService();
                loopRef[0] = loop;
                GameController fresh = new GameController(ws, new GameRenderer(), new InputService(), loop, factory, settings);
                holder[0] = fresh;
                fresh.setSessionMode(SessionMode.SINGLE);
                Scene scene = loadGameScene(fresh);
                sceneRef[0] = scene;
                scene.setOnKeyPressed(e -> { if (e.getCode() == KeyCode.F11) f11.incrementAndGet(); });
                fresh.onSceneReady(scene);
                assertTrue(loop.isRunning());
                fireKey(scene, KeyCode.F11);
                assertEquals(1, f11.get(), "F11 场景快捷键不被 InputService 覆盖");
                fireKey(scene, KeyCode.SPACE);
                return null;
            });

            Thread.sleep(140);
            runOnFx(() -> {
                GameController active = holder[0];
                assertEquals("playing", active.getSession().getSnapshot().phase(), "真实循环推进后进入 playing");
                assertTrue(active.getSession().getSnapshot().frames() > 0);
                fireKey(sceneRef[0], KeyCode.SPACE);
                return null;
            });
            Thread.sleep(60);
            runOnFx(() -> {
                GameController active = holder[0];
                assertTrue(active.getSession().getSnapshot().players().get("net-local").jumping(), "SPACE 触发本地跳跃");
                fireKey(sceneRef[0], KeyCode.ESCAPE);
                return null;
            });
            Thread.sleep(80);
            int[] pausedFrame = new int[1];
            runOnFx(() -> {
                GameController active = holder[0];
                assertEquals(SessionStatus.PAUSED, active.getSession().getStatus());
                pausedFrame[0] = active.getSession().getSnapshot().frames();
                return null;
            });
            Thread.sleep(80);
            runOnFx(() -> {
                GameController active = holder[0];
                assertEquals(pausedFrame[0], active.getSession().getSnapshot().frames(), "单人暂停后物理帧不增长");
                fireKey(sceneRef[0], KeyCode.ESCAPE);
                return null;
            });
            Thread.sleep(60);

            runOnFx(() -> {
                GameController active = holder[0];
                assertEquals(SessionStatus.RUNNING, active.getSession().getStatus());
                int beforeCloseFrames = active.getSession().getSnapshot().frames();
                allSessions.add(active.getSession());
                active.close();
                assertEquals(SessionStatus.CLOSED, active.getSession().getStatus());
                assertFalse(loopRef[0].isRunning(), "退出后 Timeline 停止");
                assertNull(ws.onMessage);
                assertNull(ws.onStateReceived);
                assertTrue(active.getSession() instanceof SinglePlayerSession
                        && ((SinglePlayerSession) active.getSession()).getSimulation().getEventBus().isClosed());
                assertEquals(1, created.size());
                int[] frameCheck = {beforeCloseFrames};
                sceneRef[0].getProperties().put("frameCheck", frameCheck);
                return null;
            });
            Thread.sleep(60);
            runOnFx(() -> {
                int[] frameCheck = (int[]) sceneRef[0].getProperties().get("frameCheck");
                assertEquals(frameCheck[0], allSessions.get(allSessions.size() - 1).getSnapshot().frames(),
                        "关闭会话后不再产生残留 tick");
                fireKey(sceneRef[0], KeyCode.F11);
                assertEquals(2, f11.get(), "InputService.detach 不误删场景原有 F11 监听");
                return null;
            });
        }
        assertEquals(3, new HashSet<>(allSessions).size(), "每次进入都创建独立会话实例");
    }


    @Test
    void fourModesCreateDistinctSessionsAndDedicatedUiDoesNotRunAuthorityLocally() throws Exception {
        FakeWs ws = new FakeWs();
        ClientSettings settings = new ClientSettings();
        List<ClientGameSession> all = new ArrayList<>();
        GameController[] holder = new GameController[1];
        Scene[] currentScene = new Scene[1];

        for (SessionMode mode : SessionMode.values()) {
            GameLoopService[] loopRef = new GameLoopService[1];
            List<ClientGameSession> created = new ArrayList<>();
            SessionNetworkBridge bridge = new SessionNetworkBridge() {
                @Override public void sendInput(com.wallrunner.shared.command.GameCommand command) {
                    ws.inputs.add(command.action() + ":" + command.sequence());
                }
                @Override public void sendState(com.wallrunner.shared.snapshot.GameSnapshot snapshot,
                                                Map<String, Long> inputAcks) { }
            };
            GameSessionFactory factory = new GameSessionFactory(ws, settings) {
                @Override public ClientGameSession create(SessionMode m) {
                    ClientGameSession s = GameSessionFactory.createDetached(m, "net-local",
                            new Player("net-local", "玩家"), bridge, true);
                    created.add(s);
                    return s;
                }
            };

            runOnFx(() -> {
                GameLoopService loop = new GameLoopService();
                loopRef[0] = loop;
                GameController gc = new GameController(ws, new GameRenderer(), new InputService(), loop, factory, settings);
                gc.setSessionMode(mode);
                Scene scene = loadGameScene(gc);
                gc.onSceneReady(scene);
                holder[0] = gc;
                currentScene[0] = scene;
                return null;
            });
            Thread.sleep(50);
            assertEquals(1, created.size());
            ClientGameSession session = created.get(0);
            all.add(session);
            assertEquals(SessionStatus.RUNNING, session.getStatus());

            if (mode == SessionMode.DEDICATED) {
                int inputBase = ws.inputs.size();
                runOnFx(() -> { fireKey(currentScene[0], KeyCode.SPACE); return null; });
                Thread.sleep(80);
                assertTrue(ws.inputs.size() > inputBase, "Dedicated 菜单点击发送 start 输入");
                assertEquals("menu", session.getSnapshot().phase(), "未收到权威状态前客户端不自行进入 playing");

                GameState auth = new GameState();
                auth.setPhase("playing");
                auth.setFrames(500);
                Player p = new Player("net-local", "玩家");
                p.setY(-80);
                auth.getPlayers().put("net-local", p);
                ws.onStateReceived.accept(auth); // 模拟网络线程回调
                Thread.sleep(90);
                assertEquals("playing", session.getSnapshot().phase());
                assertEquals(500, session.getSnapshot().frames());
                Thread.sleep(80);
                assertEquals(500, session.getSnapshot().frames(), "无新权威快照时 Dedicated 客户端不自行推进帧号");

                if (ws.onMessage != null) {
                    ws.onMessage.accept(Map.of("type", "player_joined", "playerId", "other-p", "name", "O"));
                }
            }
            if (mode == SessionMode.RELAY_HOST) {
                // 从非 FX 线程触发网络消息回调
                Thread wsThread = new Thread(() -> ws.onMessage.accept(Map.of(
                        "type", "player_joined", "playerId", "guest-1", "name", "Guest1")));
                wsThread.start();
                wsThread.join();
                Thread.sleep(80);
                assertTrue(session.getSnapshot().players().containsKey("guest-1"), "网络线程加入请求经队列在房主模拟线程生效");
            }

            runOnFx(() -> { holder[0].close(); assertFalse(loopRef[0].isRunning()); return null; });
            assertEquals(SessionStatus.CLOSED, session.getStatus());
        }
        assertEquals(4, new HashSet<>(all).size());
    }

    @Test
    void settingsAndMenuFxmlLoadAndSaveThroughRepository() throws Exception {
        ClientSettings settings = new ClientSettings();
        settings.setPlayerName("FXML玩家");
        SettingsRepository memoryRepo = new SettingsRepository() {
            private ClientSettings snapshot = settings;
            @Override public ClientSettings load() { return snapshot; }
            @Override public void save(ClientSettings s) { snapshot = s; }
        };
        AtomicInteger closes = new AtomicInteger();

        runOnFx(() -> {
            SettingsController sc = new SettingsController(settings, memoryRepo);
            sc.setOnClose(closes::incrementAndGet);
            FXMLLoader loader = new FXMLLoader(getClass().getResource("/com/wallrunner/client/view/settings.fxml"));
            loader.setControllerFactory(clazz -> sc);
            Parent root = loader.load();
            Scene scene = new Scene(root, 400, 700);

            ((TextField) field(sc, "nameField")).setText("新名字");
            ((CheckBox) field(sc, "soundCheck")).setSelected(false);
            ((CheckBox) field(sc, "showFpsCheck")).setSelected(false);
            ((TextField) field(sc, "serverPortField")).setText("19001");

            // 按键监听中取消：事件过滤器应移除且按钮恢复
            Button addKey = (Button) field(sc, "btnAddJumpKey");
            addKey.fire();
            assertTrue(addKey.isDisabled());
            invokePrivate(sc, "onCancel");
            assertFalse(addKey.isDisabled());
            assertEquals(1, closes.get());

            invokePrivate(sc, "onSave");
            assertEquals(2, closes.get());
            assertEquals("新名字", settings.getPlayerName());
            assertFalse(settings.isSoundEnabled());
            assertFalse(settings.isShowFps());
            assertEquals(19001, settings.getServerPort());

            FakeWs ws = new FakeWs();
            MenuController mc = new MenuController(ws, settings, memoryRepo);
            FXMLLoader menuLoader = new FXMLLoader(getClass().getResource("/com/wallrunner/client/view/menu.fxml"));
            menuLoader.setControllerFactory(clazz -> mc);
            Parent menuRoot = menuLoader.load();
            assertEquals("新名字", ((TextField) field(mc, "playerNameField")).getText());
            return null;
        });
    }

    private static Object field(Object target, String name) {
        try {
            var f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(target);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void invokePrivate(Object target, String name) throws Exception {
        Method m = target.getClass().getDeclaredMethod(name);
        m.setAccessible(true);
        m.invoke(target);
    }

    private static Scene loadGameScene(GameController gc) throws Exception {
        FXMLLoader loader = new FXMLLoader(GameControllerUiLifecycleTest.class
                .getResource("/com/wallrunner/client/view/game.fxml"));
        loader.setControllerFactory(clazz -> gc);
        Parent root = loader.load();
        Scene scene = new Scene(root, 640, 780);
        String css = GameControllerUiLifecycleTest.class
                .getResource("/com/wallrunner/client/css/client-theme.css").toExternalForm();
        scene.getStylesheets().add(css);
        return scene;
    }

    private static void fireKey(Scene scene, KeyCode code) {
        javafx.event.Event.fireEvent(scene.getRoot(), new KeyEvent(KeyEvent.KEY_PRESSED, " ", " ", code, false, false, false, false));
        javafx.event.Event.fireEvent(scene.getRoot(), new KeyEvent(KeyEvent.KEY_RELEASED, " ", " ", code, false, false, false, false));
    }

    private static <T> T runOnFx(Callable<T> call) throws Exception {
        FutureTask<T> task = new FutureTask<>(call);
        Platform.runLater(task);
        return task.get(15, TimeUnit.SECONDS);
    }

    private static class FakeWs implements IWebSocketClient {
        final ClientSettings s = new ClientSettings();
        final List<String> inputs = new ArrayList<>();
        Consumer<GameState> onStateReceived;
        Consumer<Map<String, Object>> onMessage;
        Consumer<String> onConnectionError;
        String myId = "net-local";
        String roomId;
        @Override public boolean connect(String uri) { return true; }
        @Override public void disconnect() { }
        @Override public boolean isConnected() { return true; }
        @Override public void send(Map<String, Object> msg) { }
        @Override public void joinDedicated(String name) { }
        @Override public void createRoom(String name) { }
        @Override public void createRoom(String name, String customRoomId) { }
        @Override public void joinRoom(String roomId, String name) { }
        @Override public void sendInput(String action) { inputs.add(action); }
        @Override public void sendInput(String action, long sequence) { inputs.add(action + ":" + sequence); }
        @Override public void sendState(GameState state) { }
        @Override public void sendPong() { }
        @Override public void sendDisconnect() { }
        @Override public String getClientId() { return "client-fake"; }
        @Override public String getMyId() { return myId; }
        @Override public void setMyId(String id) { myId = id; }
        @Override public String getPlayerName() { return s.getPlayerName(); }
        @Override public void setPlayerName(String name) { s.setPlayerName(name); }
        @Override public String getCurrentRoomId() { return roomId; }
        @Override public void setCurrentRoomId(String id) { roomId = id; }
        @Override public double getTimeBonusInterval() { return s.getTimeBonusInterval(); }
        @Override public void setTimeBonusInterval(double v) { s.setTimeBonusInterval(v); }
        @Override public int getTimeBonusPoints() { return s.getTimeBonusPoints(); }
        @Override public void setTimeBonusPoints(int v) { s.setTimeBonusPoints(v); }
        @Override public void setOnStateReceived(Consumer<GameState> cb) { onStateReceived = cb; }
        @Override public void setOnMessage(Consumer<Map<String, Object>> cb) { onMessage = cb; }
        @Override public void setOnConnectionError(Consumer<String> cb) { onConnectionError = cb; }
        @Override public void loadSavedColors() { }
        @Override public String getFillColor() { return s.getFillColor(); }
        @Override public void setFillColor(String c) { s.setFillColor(c); }
        @Override public String getStrokeColor() { return s.getStrokeColor(); }
        @Override public void setStrokeColor(String c) { s.setStrokeColor(c); }
        @Override public double getStrokeWidth() { return s.getStrokeWidth(); }
        @Override public void setStrokeWidth(double w) { s.setStrokeWidth(w); }
        @Override public String getServerAddress() { return s.getServerAddress(); }
        @Override public void setServerAddress(String a) { s.setServerAddress(a); }
        @Override public int getServerPort() { return s.getServerPort(); }
        @Override public void setServerPort(int p) { s.setServerPort(p); }
        @Override public String getServerUrl() { return "ws://localhost:8080/ws/game"; }
        @Override public boolean isShowFps() { return s.isShowFps(); }
        @Override public void setShowFps(boolean v) { s.setShowFps(v); }
        @Override public boolean isSoundEnabled() { return s.isSoundEnabled(); }
        @Override public void setSoundEnabled(boolean v) { s.setSoundEnabled(v); }
        @Override public boolean isPredictionEnabled() { return s.isPredictionEnabled(); }
        @Override public void setPredictionEnabled(boolean v) { s.setPredictionEnabled(v); }
        @Override public boolean isShowNames() { return s.isShowNames(); }
        @Override public void setShowNames(boolean v) { s.setShowNames(v); }
        @Override public long getLatency() { return 0; }
    }
}
