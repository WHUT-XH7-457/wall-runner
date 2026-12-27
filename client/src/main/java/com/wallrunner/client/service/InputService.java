package com.wallrunner.client.service;

import javafx.event.EventHandler;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 键盘输入抽象。通过事件处理器叠加监听，避免覆盖场景上的 F11 快捷键；
 * detach 可完整移除监听器供会话退出时调用。
 */
@Component
@Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
public class InputService implements IInputHandler {

    private final Set<KeyCode> pressed = new HashSet<>();
    private Consumer<String> onAction;
    private Consumer<String> onSystem;
    private Scene scene;
    private boolean settingsOpen;
    private boolean confirmOpen;
    private final Set<KeyCode> jumpKeys = new LinkedHashSet<>();
    private final EventHandler<KeyEvent> keyPressedHandler = e -> {
        if (pressed.add(e.getCode())) onKeyDown(e.getCode());
    };
    private final EventHandler<KeyEvent> keyReleasedHandler = e -> pressed.remove(e.getCode());

    public InputService() {
        jumpKeys.add(KeyCode.SPACE);
    }

    @Override
    public void attach(Scene newScene) {
        detach();
        if (newScene == null) return;
        this.scene = newScene;
        scene.addEventHandler(KeyEvent.KEY_PRESSED, keyPressedHandler);
        scene.addEventHandler(KeyEvent.KEY_RELEASED, keyReleasedHandler);
    }

    @Override
    public void detach() {
        if (scene != null) {
            scene.removeEventHandler(KeyEvent.KEY_PRESSED, keyPressedHandler);
            scene.removeEventHandler(KeyEvent.KEY_RELEASED, keyReleasedHandler);
            scene = null;
        }
        pressed.clear();
        settingsOpen = false;
        confirmOpen = false;
    }

    public void clearCallbacks() {
        onAction = null;
        onSystem = null;
    }

    @Override public void setOnAction(Consumer<String> callback) { this.onAction = callback; }
    @Override public void setOnSystem(Consumer<String> callback) { this.onSystem = callback; }
    @Override public void setSettingsOpen(boolean open) { this.settingsOpen = open; }
    @Override public void setConfirmOpen(boolean open) { this.confirmOpen = open; }

    @Override
    public void setJumpKeys(Set<KeyCode> keys) {
        jumpKeys.clear();
        if (keys != null && !keys.isEmpty()) jumpKeys.addAll(keys);
        else jumpKeys.add(KeyCode.SPACE);
    }

    @Override public Set<KeyCode> getJumpKeys() { return new LinkedHashSet<>(jumpKeys); }

    private void onKeyDown(KeyCode code) {
        if (jumpKeys.contains(code)) {
            if (settingsOpen || confirmOpen) return;
            if (onAction != null) onAction.accept("action");
        } else if (code == KeyCode.ESCAPE || code == KeyCode.P) {
            if (settingsOpen) {
                if (onSystem != null) onSystem.accept("close_settings");
            } else if (confirmOpen) {
                if (onSystem != null) onSystem.accept("dismiss_confirm");
            } else if (onSystem != null) {
                onSystem.accept("toggle_pause");
            }
        }
    }

    @Override
    public void onCanvasClick() {
        if (settingsOpen || confirmOpen) return;
        if (onAction != null) onAction.accept("action");
    }
}
