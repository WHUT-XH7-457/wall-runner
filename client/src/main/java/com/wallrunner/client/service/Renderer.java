package com.wallrunner.client.service;

/**
 * 旧类名兼容子类：统一渲染实现已迁移到 {@link GameRenderer}。
 * 未标注 Spring 组件，避免与 GameRenderer 产生两个 IRenderer Bean。
 */
@Deprecated(forRemoval = false)
public class Renderer extends GameRenderer {
    public Renderer() {
        super();
    }
}
