package com.nawiri.rentpesa.engine.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebSocketSendBlockedTest {

    private final WebSocketAuthInterceptor interceptor =
            new WebSocketAuthInterceptor(null, null, null, null, null);

    private Message<byte[]> frame(StompCommand command, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setDestination(destination);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage("{\"forged\":true}".getBytes(), accessor.getMessageHeaders());
    }

    @Test
    @DisplayName("a browser cannot push a fake order event to the admin screens")
    void sendToAdminTopicRefused() {
        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SEND, "/topic/admin/orders"), null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("a browser cannot push a fake tracking update to a buyer")
    void sendToTrackingTopicRefused() {
        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SEND, "/topic/tracking/ABC123"), null))
                .isInstanceOf(AccessDeniedException.class);
    }
}
