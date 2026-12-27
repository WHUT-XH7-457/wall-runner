package com.wallrunner.client.controller;

import com.wallrunner.client.ClientApplication;
import com.wallrunner.client.service.IWebSocketClient;
import com.wallrunner.client.settings.ClientSettings;
import com.wallrunner.client.service.InputKeyMapper;
import com.wallrunner.client.settings.PreferencesSettingsRepository;
import com.wallrunner.client.settings.SettingsRepository;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 设置面板：只编辑内存中的 ClientSettings 并通过 SettingsRepository 保存，不直接耦合网络服务或 Preferences。
 */
@Component
@Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
public class SettingsController {

    @FXML private TextField nameField;
    @FXML private CheckBox showFpsCheck;
    @FXML private CheckBox soundCheck;
    @FXML private CheckBox predictCheck;
    @FXML private VBox jumpKeysContainer;
    @FXML private Button btnAddJumpKey;
    @FXML private Label jumpKeyHint;
    @FXML private TextField timeIntervalField;
    @FXML private TextField timePointsField;
    @FXML private CheckBox autoColorCheck;
    @FXML private VBox customColorBox;
    @FXML private TextField fillColorField;
    @FXML private TextField strokeColorField;
    @FXML private javafx.scene.layout.Region fillColorPreview;
    @FXML private javafx.scene.layout.Region strokeColorPreview;
    @FXML private ColorPicker fillColorPicker;
    @FXML private ColorPicker strokeColorPicker;
    @FXML private Slider strokeWidthSlider;
    @FXML private Label strokeWidthValueLabel;
    @FXML private TextField serverAddressField;
    @FXML private TextField serverPortField;
    @FXML private ComboBox<String> themeSelector;

    private final ClientSettings settings;
    private final SettingsRepository repository;
    private final IWebSocketClient legacyWs;

    private Runnable onClose;
    private boolean listeningForKey = false;
    private final Set<KeyCode> pendingJumpKeys = new LinkedHashSet<>();

    private static final String[] PRESET_COLORS = {
        "#e94560", "#3498db", "#f1c40f", "#2ecc71", "#9b59b6", "#e67e22", "#1abc9c", "#34495e"
    };
    private static final String[] PRESET_STROKES = {
        "#c0392b", "#2980b9", "#d4ac0d", "#27ae60", "#8e44ad", "#d35400", "#16a085", "#2c3e50"
    };

    @Autowired
    public SettingsController(ClientSettings settings, SettingsRepository repository) {
        this.settings = settings;
        this.repository = repository;
        this.legacyWs = null;
    }

    /** 兼容旧直接实例化构造器；同步回 ws 兼容访问器。 */
    public SettingsController(IWebSocketClient wsService) {
        this.legacyWs = wsService;
        this.settings = new ClientSettings();
        this.repository = new PreferencesSettingsRepository();
        settings.setPlayerName(wsService.getPlayerName());
        settings.setShowFps(wsService.isShowFps());
        settings.setSoundEnabled(wsService.isSoundEnabled());
        settings.setPredictionEnabled(wsService.isPredictionEnabled());
        settings.setFillColor(wsService.getFillColor());
        settings.setStrokeColor(wsService.getStrokeColor());
        settings.setStrokeWidth(wsService.getStrokeWidth());
        settings.setTimeBonusInterval(wsService.getTimeBonusInterval());
        settings.setTimeBonusPoints(wsService.getTimeBonusPoints());
        settings.setServerAddress(wsService.getServerAddress());
        settings.setServerPort(wsService.getServerPort());
    }

    public void setOnClose(Runnable onClose) { this.onClose = onClose; }

    @FXML
    private void initialize() {
        nameField.setText(settings.getPlayerName());
        showFpsCheck.setSelected(settings.isShowFps());
        soundCheck.setSelected(settings.isSoundEnabled());
        predictCheck.setSelected(settings.isPredictionEnabled());

        pendingJumpKeys.clear();
        pendingJumpKeys.addAll(InputKeyMapper.parseKeys(settings.getJumpKeys()));
        refreshJumpKeysUI();

        timeIntervalField.setText(String.valueOf(settings.getTimeBonusInterval()));
        timePointsField.setText(String.valueOf(settings.getTimeBonusPoints()));
        if (serverAddressField != null) serverAddressField.setText(settings.getServerAddress());
        if (serverPortField != null) serverPortField.setText(String.valueOf(settings.getServerPort()));

        if (themeSelector != null) {
            themeSelector.getItems().addAll("深色", "浅色");
            themeSelector.setValue(settings.getTheme());
        }

        boolean autoColor = settings.isAutoColor();
        if (autoColorCheck != null) {
            autoColorCheck.setSelected(autoColor);
            autoColorCheck.selectedProperty().addListener((obs, old, val) -> {
                if (customColorBox != null) {
                    customColorBox.setVisible(!val);
                    customColorBox.setManaged(!val);
                }
            });
        }
        if (customColorBox != null) {
            customColorBox.setVisible(!autoColor);
            customColorBox.setManaged(!autoColor);
        }

        String savedFill = settings.getFillColor();
        String savedStroke = settings.getStrokeColor();
        if (fillColorField != null) fillColorField.setText(savedFill);
        if (strokeColorField != null) strokeColorField.setText(savedStroke);

        if (fillColorPicker != null) {
            fillColorPicker.setValue(savedFill.isEmpty() ? Color.web("#4ecca3") : Color.web(savedFill));
            fillColorPicker.setOnAction(e -> {
                fillColorField.setText(colorToHex(fillColorPicker.getValue()));
                updateColorPreviews();
            });
        }
        if (strokeColorPicker != null) {
            strokeColorPicker.setValue(savedStroke.isEmpty() ? Color.web("#3db892") : Color.web(savedStroke));
            strokeColorPicker.setOnAction(e -> {
                strokeColorField.setText(colorToHex(strokeColorPicker.getValue()));
                updateColorPreviews();
            });
        }
        updateColorPreviews();

        if (strokeWidthSlider != null) {
            strokeWidthSlider.setMin(0.5);
            strokeWidthSlider.setMax(3.0);
            strokeWidthSlider.setValue(settings.getStrokeWidth());
            strokeWidthSlider.setBlockIncrement(0.1);
            strokeWidthSlider.valueProperty().addListener((obs, old, val) -> {
                if (strokeWidthValueLabel != null) strokeWidthValueLabel.setText(String.format("%.1f", val.doubleValue()));
            });
        }
        if (strokeWidthValueLabel != null) strokeWidthValueLabel.setText(String.format("%.1f", settings.getStrokeWidth()));

        btnAddJumpKey.setOnAction(e -> startListeningForKey());
        jumpKeyHint.setText("点击上方按钮后，按下想绑定的按键");
    }

    @FXML private void onFillPreset1() { setFillColor(PRESET_COLORS[0]); }
    @FXML private void onFillPreset2() { setFillColor(PRESET_COLORS[1]); }
    @FXML private void onFillPreset3() { setFillColor(PRESET_COLORS[2]); }
    @FXML private void onFillPreset4() { setFillColor(PRESET_COLORS[3]); }
    @FXML private void onFillPreset5() { setFillColor(PRESET_COLORS[4]); }
    @FXML private void onFillPreset6() { setFillColor(PRESET_COLORS[5]); }
    @FXML private void onFillPreset7() { setFillColor(PRESET_COLORS[6]); }
    @FXML private void onFillPreset8() { setFillColor(PRESET_COLORS[7]); }
    @FXML private void onStrokePreset1() { setStrokeColor(PRESET_STROKES[0]); }
    @FXML private void onStrokePreset2() { setStrokeColor(PRESET_STROKES[1]); }
    @FXML private void onStrokePreset3() { setStrokeColor(PRESET_STROKES[2]); }
    @FXML private void onStrokePreset4() { setStrokeColor(PRESET_STROKES[3]); }
    @FXML private void onStrokePreset5() { setStrokeColor(PRESET_STROKES[4]); }
    @FXML private void onStrokePreset6() { setStrokeColor(PRESET_STROKES[5]); }
    @FXML private void onStrokePreset7() { setStrokeColor(PRESET_STROKES[6]); }
    @FXML private void onStrokePreset8() { setStrokeColor(PRESET_STROKES[7]); }

    private void setFillColor(String hex) {
        if (fillColorField != null) fillColorField.setText(hex);
        if (fillColorPicker != null) fillColorPicker.setValue(Color.web(hex));
        updateColorPreviews();
    }

    private void setStrokeColor(String hex) {
        if (strokeColorField != null) strokeColorField.setText(hex);
        if (strokeColorPicker != null) strokeColorPicker.setValue(Color.web(hex));
        updateColorPreviews();
    }

    private String colorToHex(Color c) {
        return String.format("#%02X%02X%02X", (int) Math.round(c.getRed() * 255),
                (int) Math.round(c.getGreen() * 255), (int) Math.round(c.getBlue() * 255));
    }

    private void startListeningForKey() {
        if (listeningForKey) return;
        listeningForKey = true;
        jumpKeyHint.setText("请按下想绑定的按键... (按 ESC 取消)");
        btnAddJumpKey.setDisable(true);
        Platform.runLater(() -> {
            if (btnAddJumpKey.getScene() != null) {
                btnAddJumpKey.getScene().addEventFilter(KeyEvent.KEY_PRESSED, this::onKeyPressedWhileListening);
            }
        });
    }

    private void onKeyPressedWhileListening(KeyEvent e) {
        if (!listeningForKey) return;
        KeyCode code = e.getCode();
        if (code == KeyCode.ESCAPE) {
            stopListening();
            return;
        }
        if (code == KeyCode.UNDEFINED || code.isModifierKey() || code.isFunctionKey() || code.isNavigationKey()) return;
        pendingJumpKeys.add(code);
        refreshJumpKeysUI();
        stopListening();
        e.consume();
    }

    private void stopListening() {
        listeningForKey = false;
        if (jumpKeyHint != null) jumpKeyHint.setText("点击上方按钮后，按下想绑定的按键");
        if (btnAddJumpKey != null) btnAddJumpKey.setDisable(false);
        if (btnAddJumpKey != null && btnAddJumpKey.getScene() != null) {
            btnAddJumpKey.getScene().removeEventFilter(KeyEvent.KEY_PRESSED, this::onKeyPressedWhileListening);
        }
    }

    private void refreshJumpKeysUI() {
        jumpKeysContainer.getChildren().clear();
        for (KeyCode key : pendingJumpKeys) {
            HBox row = new HBox(8);
            row.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
            Label lbl = new Label(key.getName());
            lbl.setStyle("-fx-text-fill: #4ecca3; -fx-font-size: 14px; -fx-font-weight: bold;");
            Button del = new Button("✕");
            del.setStyle("-fx-background-color: #e94560; -fx-text-fill: white; -fx-font-size: 11px; -fx-padding: 2 8; -fx-background-radius: 4;");
            del.setOnAction(e -> { pendingJumpKeys.remove(key); refreshJumpKeysUI(); });
            row.getChildren().addAll(lbl, del);
            jumpKeysContainer.getChildren().add(row);
        }
    }

    @FXML
    private void onSave() {
        settings.setPlayerName(nameField.getText());
        settings.setShowFps(showFpsCheck.isSelected());
        settings.setSoundEnabled(soundCheck.isSelected());
        settings.setPredictionEnabled(predictCheck.isSelected());
        settings.setJumpKeys(InputKeyMapper.serializeKeys(pendingJumpKeys));

        try {
            settings.setTimeBonusInterval(Double.parseDouble(timeIntervalField.getText().trim()));
        } catch (NumberFormatException e) {
            settings.setTimeBonusInterval(5.0);
        }
        try {
            settings.setTimeBonusPoints(Integer.parseInt(timePointsField.getText().trim()));
        } catch (NumberFormatException e) {
            settings.setTimeBonusPoints(10);
        }

        if (serverAddressField != null && !serverAddressField.getText().trim().isEmpty()) {
            settings.setServerAddress(serverAddressField.getText().trim());
        }
        if (serverPortField != null) {
            try { settings.setServerPort(Integer.parseInt(serverPortField.getText().trim())); }
            catch (NumberFormatException e) { settings.setServerPort(8080); }
        }
        if (themeSelector != null && themeSelector.getValue() != null) settings.setTheme(themeSelector.getValue());

        boolean auto = autoColorCheck != null && autoColorCheck.isSelected();
        settings.setAutoColor(auto);
        if (auto) {
            settings.setFillColor("");
            settings.setStrokeColor("");
        } else {
            String fill = fillColorField != null ? fillColorField.getText().trim() : "";
            String stroke = strokeColorField != null ? strokeColorField.getText().trim() : "";
            if (isValidHexColor(fill)) settings.setFillColor(fill);
            if (isValidHexColor(stroke)) settings.setStrokeColor(stroke);
            settings.setStrokeWidth(strokeWidthSlider != null ? strokeWidthSlider.getValue() : 0.6);
        }

        repository.save(settings);
        if (legacyWs != null) mirrorToLegacyWs();
        close();
    }

    private void mirrorToLegacyWs() {
        legacyWs.setPlayerName(settings.getPlayerName());
        legacyWs.setShowFps(settings.isShowFps());
        legacyWs.setSoundEnabled(settings.isSoundEnabled());
        legacyWs.setPredictionEnabled(settings.isPredictionEnabled());
        legacyWs.setTimeBonusInterval(settings.getTimeBonusInterval());
        legacyWs.setTimeBonusPoints(settings.getTimeBonusPoints());
        legacyWs.setFillColor(settings.getFillColor());
        legacyWs.setStrokeColor(settings.getStrokeColor());
        legacyWs.setStrokeWidth(settings.getStrokeWidth());
        legacyWs.setServerAddress(settings.getServerAddress());
        legacyWs.setServerPort(settings.getServerPort());
    }

    @FXML private void onCancel() { close(); }

    private void updateColorPreviews() {
        if (fillColorPreview != null) {
            String fill = fillColorField != null ? fillColorField.getText().trim() : "";
            fillColorPreview.setStyle("-fx-background-color: " + (isValidHexColor(fill) ? fill : "#333")
                    + "; -fx-background-radius: 6; -fx-border-radius: 6; -fx-border-color: #666; -fx-border-width: 2;");
        }
        if (strokeColorPreview != null) {
            String stroke = strokeColorField != null ? strokeColorField.getText().trim() : "";
            strokeColorPreview.setStyle("-fx-background-color: " + (isValidHexColor(stroke) ? stroke : "#333")
                    + "; -fx-background-radius: 6; -fx-border-radius: 6; -fx-border-color: #666; -fx-border-width: 2;");
        }
    }

    private boolean isValidHexColor(String hex) {
        return hex != null && hex.matches("#[0-9A-Fa-f]{6}");
    }

    private void close() {
        stopListening();
        if (onClose != null) onClose.run();
        else backToMenu();
    }

    private void backToMenu() {
        ClientApplication.switchScene("/com/wallrunner/client/view/menu.fxml");
    }
}
