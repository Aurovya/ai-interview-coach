package com.mirror.agent.config;

import com.mirror.agent.handler.WebSocketHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final WebSocketHandler webSocketHandler;
    private final AppConfig appConfig;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        String[] allowedOrigins = appConfig.getSecurity().getWebsocketAllowedOrigins()
                .toArray(String[]::new);
        registry.addHandler(webSocketHandler, "/ws")
                .setAllowedOrigins(allowedOrigins);
    }

    /**
     * 放大 WebSocket 消息缓冲区与空闲超时。
     *
     * <p>文件通过 base64 文本消息上传；上限由配置控制，避免公网环境被超大请求拖垮。</p>
     */
    @Bean
    public ServletServerContainerFactoryBean createWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        int maxTextBytes = appConfig.getSecurity().getMaxWebSocketTextBytes();
        container.setMaxTextMessageBufferSize(maxTextBytes);
        container.setMaxBinaryMessageBufferSize(maxTextBytes);
        container.setMaxSessionIdleTimeout(appConfig.getSecurity().getWebSocketIdleTimeoutMs());
        return container;
    }
}
