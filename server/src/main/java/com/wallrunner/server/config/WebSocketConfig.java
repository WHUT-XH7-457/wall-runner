package com.wallrunner.server.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;
import org.springframework.web.socket.server.support.HttpSessionHandshakeInterceptor;

import com.wallrunner.server.handler.GameWebSocketHandler;

/** WebSocket 端点与容器消息大小限制配置。 */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final GameWebSocketHandler gameWebSocketHandler;
    private final int maxMessageSize;

    public WebSocketConfig(GameWebSocketHandler gameWebSocketHandler,
                          @Value("${spring.websocket.max-text-message-size:65536}") int maxMessageSize) {
        this.gameWebSocketHandler = gameWebSocketHandler;
        this.maxMessageSize = maxMessageSize > 0 ? maxMessageSize : 65536;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(gameWebSocketHandler, "/ws/game")
                .addInterceptors(new HttpSessionHandshakeInterceptor())
                .setAllowedOrigins("*");
    }

    @Bean
    public ServletServerContainerFactoryBean wallRunnerWebSocketContainer() {
        ServletServerContainerFactoryBean bean = new ServletServerContainerFactoryBean();
        bean.setMaxTextMessageBufferSize(maxMessageSize);
        bean.setMaxBinaryMessageBufferSize(maxMessageSize);
        return bean;
    }
}
