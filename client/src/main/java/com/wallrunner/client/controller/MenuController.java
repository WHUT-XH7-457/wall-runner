package com.wallrunner.client.controller;

import com.wallrunner.client.ClientApplication;
import com.wallrunner.client.service.IStateManager;
import com.wallrunner.client.service.IWebSocketClient;
import com.wallrunner.client.session.SessionMode;
import com.wallrunner.client.settings.ClientSettings;
import com.wallrunner.client.settings.SettingsRepository;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** 主菜单交互：模式选择与设置读写；网络配置统一走 ClientSettings。 */
@Component
public class MenuController {

    @FXML private TextField playerNameField;
    @FXML private TextField joinRoomField;
    @FXML private TextField customRoomField;
    @FXML private Button btnSingle;
    @FXML private Button btnDedicated;
    @FXML private Button btnCreateRoom;
    @FXML private Button btnJoinRoom;
    @FXML private Button btnSettings;
    @FXML private Button btnCopyRoom;
    @FXML private javafx.scene.control.Label roomCodeLabel;

    private final IWebSocketClient wsService;
    private final IStateManager legacyStateManager;
    private final ClientSettings settings;
    private final SettingsRepository repository;

    @Autowired
    public MenuController(IWebSocketClient wsService, ClientSettings settings, SettingsRepository repository) {
        this.wsService = wsService;
        this.settings = settings;
        this.repository = repository;
        this.legacyStateManager = null;
    }

    public MenuController(IWebSocketClient wsService, IStateManager stateManager) {
        this.wsService = wsService;
        this.legacyStateManager = stateManager;
        this.settings = null;
        this.repository = null;
    }

    @FXML
    private void initialize() {
        if (settings != null) {
            playerNameField.setText(settings.getPlayerName());
            playerNameField.textProperty().addListener((obs, old, val) -> {
                settings.setPlayerName(val);
                wsService.setPlayerName(val);
            });
        } else {
            playerNameField.setText(legacyStateManager.loadSavedName());
            playerNameField.textProperty().addListener((obs, old, val) -> {
                legacyStateManager.saveName(val);
                wsService.setPlayerName(val);
            });
        }
        if (btnCopyRoom != null) { btnCopyRoom.setVisible(false); btnCopyRoom.setManaged(false); }
        if (roomCodeLabel != null) { roomCodeLabel.setVisible(false); roomCodeLabel.setManaged(false); }
    }

    private String getName() {
        String name = playerNameField.getText().trim();
        return name.isEmpty() ? "玩家" : name;
    }

    private void saveName() {
        if (settings != null) {
            settings.setPlayerName(getName());
            repository.save(settings);
        } else {
            legacyStateManager.saveName(playerNameField.getText());
        }
        wsService.setPlayerName(getName());
    }

    private void setButtonsDisabled(boolean disabled) {
        btnSingle.setDisable(disabled);
        btnDedicated.setDisable(disabled);
        btnCreateRoom.setDisable(disabled);
        btnJoinRoom.setDisable(disabled);
    }

    private void restoreButtons() { Platform.runLater(() -> setButtonsDisabled(false)); }

    @FXML
    private void onSinglePlayer() {
        saveName();
        setButtonsDisabled(true);
        ClientApplication.switchScene("/com/wallrunner/client/view/game.fxml", SessionMode.SINGLE);
    }

    @FXML
    private void onDedicated() {
        saveName();
        setButtonsDisabled(true);
        wsService.setOnConnectionError(errMsg -> Platform.runLater(() -> { showAlert(errMsg); restoreButtons(); }));
        if (!wsService.isConnected() && !wsService.connect(wsService.getServerUrl())) return;
        wsService.joinDedicated(getName());
        ClientApplication.switchScene("/com/wallrunner/client/view/game.fxml", SessionMode.DEDICATED);
    }

    @FXML
    private void onCreateRoom() {
        saveName();
        String customId = customRoomField != null ? customRoomField.getText().trim().toUpperCase() : "";
        if (!customId.isEmpty() && !customId.matches("[A-Z0-9]+")) {
            showAlert("房间码只能包含大写字母和数字");
            return;
        }
        setButtonsDisabled(true);
        wsService.setOnConnectionError(errMsg -> Platform.runLater(() -> { showAlert(errMsg); restoreButtons(); }));
        if (!wsService.isConnected() && !wsService.connect(wsService.getServerUrl())) return;
        wsService.createRoom(getName(), customId.isEmpty() ? null : customId);
        ClientApplication.switchScene("/com/wallrunner/client/view/game.fxml", SessionMode.RELAY_HOST);
    }

    @FXML
    private void onJoinRoom() {
        String roomId = joinRoomField.getText().trim().toUpperCase();
        if (roomId.isEmpty()) { showAlert("请输入房间号"); return; }
        if (!roomId.matches("[A-Z0-9]+")) { showAlert("房间码只能包含大写字母和数字"); return; }
        saveName();
        setButtonsDisabled(true);
        wsService.setOnConnectionError(errMsg -> Platform.runLater(() -> { showAlert(errMsg); restoreButtons(); }));
        if (!wsService.isConnected() && !wsService.connect(wsService.getServerUrl())) return;
        wsService.joinRoom(roomId, getName());
        ClientApplication.switchScene("/com/wallrunner/client/view/game.fxml", SessionMode.RELAY_GUEST);
    }

    @FXML
    private void onCopyRoomCode() {
        String roomId = wsService.getCurrentRoomId();
        if (roomId != null && !roomId.isEmpty()) {
            ClipboardContent content = new ClipboardContent();
            content.putString(roomId);
            Clipboard.getSystemClipboard().setContent(content);
            showAlert("房间码已复制到剪贴板: " + roomId);
        }
    }

    @FXML
    private void onOpenSettings() {
        ClientApplication.switchScene("/com/wallrunner/client/view/settings.fxml");
    }

    private void showAlert(String msg) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("提示");
        alert.setHeaderText(null);
        alert.setContentText(msg);
        alert.showAndWait();
    }
}
