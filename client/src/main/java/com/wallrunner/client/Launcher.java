package com.wallrunner.client;

import javafx.application.Application;

/**
 * 非 Application 启动入口。
 *
 * Java 启动器直接运行 Application 子类时会强制检查 JavaFX 模块路径；
 * 通过本入口启动可仅依赖 Maven classpath 中的 JavaFX 依赖，便于 IDE 调试。
 */
public final class Launcher {

    private Launcher() {
    }

    public static void main(String[] args) {
        Application.launch(ClientApplication.class, args);
    }
}
