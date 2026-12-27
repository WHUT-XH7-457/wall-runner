package com.wallrunner.client;

import com.wallrunner.client.controller.GameController;
import com.wallrunner.client.session.SessionMode;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.stage.Stage;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.PropertySource;

/**
 * JavaFX 桌面客户端入口。
 * 场景切换前释放上一个控制器/会话；通过控制器工厂向新 GameController 传入显式模式。
 */
@ComponentScan(basePackages = "com.wallrunner.client")
@PropertySource("classpath:client.properties")
public class ClientApplication extends Application {

    private static ApplicationContext context;
    private static Stage primaryStage;
    private static AutoCloseable activeGameController;
    private static final double DEFAULT_WIDTH = 640;
    private static final double DEFAULT_HEIGHT = 780;

    @Override
    public void init() {
        try {
            context = new AnnotationConfigApplicationContext(ClientApplication.class);
        } catch (Exception e) {
            System.err.println("[Client] Spring Context 初始化失败: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }

    @Override
    public void start(Stage stage) {
        primaryStage = stage;
        primaryStage.setTitle("墙间跑酷 — 联机版");
        primaryStage.setResizable(true);
        primaryStage.setMinWidth(480);
        primaryStage.setMinHeight(400);
        primaryStage.setOnCloseRequest(e -> closeActiveController());
        switchScene("/com/wallrunner/client/view/menu.fxml");
        primaryStage.show();
    }

    @Override
    public void stop() {
        closeActiveController();
        if (context instanceof AnnotationConfigApplicationContext concrete) concrete.close();
    }

    private static void closeActiveController() {
        AutoCloseable previous = activeGameController;
        activeGameController = null;
        if (previous != null) {
            try {
                previous.close();
            } catch (Exception e) {
                System.err.println("[Client] Close session failed: " + e.getMessage());
            }
        }
    }

    public static void switchScene(String fxmlPath) {
        switchSceneInternal(fxmlPath, null);
    }

    public static void switchScene(String fxmlPath, SessionMode mode) {
        switchSceneInternal(fxmlPath, mode);
    }

    private static void switchSceneInternal(String fxmlPath, SessionMode mode) {
        closeActiveController();
        try {
            FXMLLoader loader = new FXMLLoader(ClientApplication.class.getResource(fxmlPath));
            loader.setControllerFactory(clazz -> {
                Object bean = context.getBean(clazz);
                if (bean instanceof GameController gc && mode != null) {
                    gc.setSessionMode(mode);
                }
                return bean;
            });
            Parent root = loader.load();

            double w;
            double h;
            Scene oldScene = primaryStage.getScene();
            if (oldScene != null) {
                w = oldScene.getWidth();
                h = oldScene.getHeight();
            } else {
                w = DEFAULT_WIDTH;
                h = DEFAULT_HEIGHT;
            }
            Scene scene = new Scene(root, w, h);
            scene.getStylesheets().add(ClientApplication.class.getResource(
                    "/com/wallrunner/client/css/client-theme.css").toExternalForm());
            scene.setOnKeyPressed(e -> {
                if (e.getCode() == KeyCode.F11) primaryStage.setFullScreen(!primaryStage.isFullScreen());
            });
            primaryStage.setScene(scene);
            if (oldScene == null) {
                primaryStage.setWidth(DEFAULT_WIDTH);
                primaryStage.setHeight(DEFAULT_HEIGHT);
            }

            Object controller = loader.getController();
            if (controller instanceof GameController gc) {
                activeGameController = gc;
                gc.onSceneReady(scene);
            }
        } catch (Exception e) {
            System.err.println("[Client] Scene switch failed: " + e.getMessage());
            e.printStackTrace();
        }
    }

    public static Stage getPrimaryStage() { return primaryStage; }
    public static ApplicationContext getContext() { return context; }

    public static void main(String[] args) {
        launch(args);
    }
}
