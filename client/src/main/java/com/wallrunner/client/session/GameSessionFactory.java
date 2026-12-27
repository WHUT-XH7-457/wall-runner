package com.wallrunner.client.session;

import com.wallrunner.client.service.IWebSocketClient;
import com.wallrunner.client.settings.ClientSettings;
import com.wallrunner.shared.command.GameCommand;
import com.wallrunner.shared.entity.Player;
import com.wallrunner.shared.snapshot.GameSnapshot;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.function.BooleanSupplier;

/** 每次进入游戏创建全新的会话实例，不在 Spring 单例缓存中复用模拟状态。 */
@Component
public class GameSessionFactory {

    private final IWebSocketClient ws;
    private final ClientSettings settings;

    @Autowired
    public GameSessionFactory(IWebSocketClient ws, ClientSettings settings) {
        this.ws = ws;
        this.settings = settings;
    }

    public ClientGameSession create(SessionMode mode) {
        String id = ws.getMyId() != null && !ws.getMyId().isEmpty() ? ws.getMyId() : ws.getClientId();
        String playerName = ws.getPlayerName() != null ? ws.getPlayerName() : settings.getPlayerName();
        Player template = new Player(id, playerName);
        if (!settings.isAutoColor() && !settings.getFillColor().isEmpty()) {
            template.setFillColor(settings.getFillColor());
            template.setStrokeColor(settings.getStrokeColor());
        }
        template.setStrokeWidth(settings.getStrokeWidth());
        SessionNetworkBridge bridge = new SessionNetworkBridge() {
            @Override public void sendInput(GameCommand command) {
                ws.sendInput(command.action(), command.sequence());
            }
            @Override public void sendState(GameSnapshot snapshot, Map<String, Long> inputAcks) {
                ws.sendState(snapshot, inputAcks);
            }
            @Override public void sendDisconnect() { ws.sendDisconnect(); }
        };
        long seed = System.nanoTime();
        double interval = settings.getTimeBonusInterval();
        int points = settings.getTimeBonusPoints();
        return switch (mode) {
            case SINGLE -> new SinglePlayerSession(id, template, seed, interval, points);
            case RELAY_HOST -> new RelayHostSession(id, template, seed, interval, points, bridge);
            case DEDICATED -> new DedicatedSession(id, template, bridge, settings::isPredictionEnabled, System::nanoTime, seed);
            case RELAY_GUEST -> new RelayGuestSession(id, template, bridge, settings::isPredictionEnabled, System::nanoTime, seed);
        };
    }

    /** 纯 Java 测试/嵌入式构造入口。 */
    public static ClientGameSession createDetached(SessionMode mode, String localPlayerId, Player template,
                                                   SessionNetworkBridge bridge, boolean predictionEnabled) {
        long seed = 42L;
        return switch (mode) {
            case SINGLE -> new SinglePlayerSession(localPlayerId, template, seed);
            case RELAY_HOST -> new RelayHostSession(localPlayerId, template, seed, 5.0, 10,
                    bridge != null ? bridge : SessionNetworkBridge.noop());
            case DEDICATED -> new DedicatedSession(localPlayerId, template, bridge, predictionEnabled, seed);
            case RELAY_GUEST -> new RelayGuestSession(localPlayerId, template, bridge, predictionEnabled, seed);
        };
    }
}
