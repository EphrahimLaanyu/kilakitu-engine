package com.nawiri.rentpesa.engine.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.util.Arrays;

/**
 * Wires up STOMP for live order updates. Two topics are published on
 * {@link com.nawiri.rentpesa.engine.serviceimpl.OrderEventPublisher}: the
 * admin feed and per-order tracking. Who can subscribe to what is handled by
 * {@link WebSocketAuthInterceptor}, not here.
 *
 * Registers a SockJS fallback for browsers that can't open a raw WebSocket,
 * plus a plain endpoint for native clients like the Flutter app.
 *
 * {@link WebSocketAuthInterceptor} is injected lazily to break a circular
 * bean dependency: it needs {@code OrderService}, which eventually needs
 * {@code SimpMessagingTemplate} through {@code DeliveryConfirmation} and
 * {@code OrderEventPublisher} - and Spring can't build that until this config
 * class is done. Lazy injection lets this class finish first.
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final WebSocketAuthInterceptor webSocketAuthInterceptor;
    private final String[] allowedOrigins;

    public WebSocketConfig(
            @Lazy WebSocketAuthInterceptor webSocketAuthInterceptor,
            @Value("${app.websocket.allowed-origins:${app.cors.allowed-origins:http://localhost:3000,http://localhost:3001,http://localhost:8085}}")
            String allowedOrigins
    ) {
        this.webSocketAuthInterceptor = webSocketAuthInterceptor;
        this.allowedOrigins = Arrays.stream((allowedOrigins == null ? "" : allowedOrigins).split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toArray(String[]::new);
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        String[] patterns = allowedOrigins.length > 0
                ? allowedOrigins
                : new String[]{"http://localhost:3000", "http://localhost:3001", "http://localhost:8085"};
        registry.addEndpoint("/ws")
                .setAllowedOriginPatterns(patterns)
                .withSockJS();
        // A second, bare registration for native WebSocket clients that skip
        // SockJS entirely (Flutter's own WebSocket client, most non-browser
        // STOMP libraries) - no fallback negotiation overhead for them.
        registry.addEndpoint("/ws").setAllowedOriginPatterns(patterns);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(webSocketAuthInterceptor);
    }
}
