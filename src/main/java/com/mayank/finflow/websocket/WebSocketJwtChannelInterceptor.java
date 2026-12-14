package com.mayank.finflow.websocket;

import com.mayank.finflow.auth.JwtService;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class WebSocketJwtChannelInterceptor implements ChannelInterceptor {
    private static final String CLIENT_SUBSCRIPTION_DESTINATION = "/user/queue/transactions";

    private final JwtService jwtService;

    public WebSocketJwtChannelInterceptor(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        // Use the message's own (mutable) accessor where there is one. Spring copies the user
        // set on CONNECT into the WebSocket session from this accessor; setting it on a copy
        // made by StompHeaderAccessor.wrap() is lost, and every later SUBSCRIBE has no user.
        StompHeaderAccessor original = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        StompHeaderAccessor accessor = original != null ? original : StompHeaderAccessor.wrap(message);
        StompCommand command = accessor.getCommand();

        if (command == StompCommand.CONNECT) {
            authenticateConnect(message, accessor);
            return original != null
                    ? message
                    : MessageBuilder.createMessage(message.getPayload(), accessor.getMessageHeaders());
        }

        if (command == StompCommand.SUBSCRIBE) {
            if (accessor.getUser() == null
                    || !CLIENT_SUBSCRIPTION_DESTINATION.equals(accessor.getDestination())) {
                throw new MessageDeliveryException(message, "Subscription is not authorized");
            }
        }

        if (command == StompCommand.SEND) {
            throw new MessageDeliveryException(message, "Client messages are not supported");
        }

        return message;
    }

    private void authenticateConnect(Message<?> message, StompHeaderAccessor accessor) {
        String authorization = accessor.getFirstNativeHeader("Authorization");
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw new MessageDeliveryException(message, "Bearer token is required");
        }

        String token = authorization.substring(7);
        if (!jwtService.isValid(token)) {
            throw new MessageDeliveryException(message, "Bearer token is invalid");
        }

        try {
            UUID userId = jwtService.extractUserId(token);
            accessor.setUser(new UsernamePasswordAuthenticationToken(
                    userId.toString(), null, AuthorityUtils.NO_AUTHORITIES));
        } catch (RuntimeException exception) {
            throw new MessageDeliveryException(message, "Bearer token has an invalid user identity");
        }
    }
}