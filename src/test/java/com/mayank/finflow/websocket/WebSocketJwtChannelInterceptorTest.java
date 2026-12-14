package com.mayank.finflow.websocket;

import com.mayank.finflow.auth.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WebSocketJwtChannelInterceptorTest {
    private static final String TOKEN = "valid-token";
    private static final UUID USER_ID = UUID.fromString("50000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_USER_ID = UUID.fromString("50000000-0000-0000-0000-000000000002");

    @Mock
    private JwtService jwtService;

    private WebSocketJwtChannelInterceptor interceptor;
    private MessageChannel channel;

    @BeforeEach
    void setUp() {
        interceptor = new WebSocketJwtChannelInterceptor(jwtService);
        channel = mock(MessageChannel.class);
    }

    @Test
    void validConnectSetsPrincipalFromJwtSubject() {
        when(jwtService.isValid(TOKEN)).thenReturn(true);
        when(jwtService.extractUserId(TOKEN)).thenReturn(USER_ID);

        Message<?> authenticated = interceptor.preSend(connectMessage("Bearer " + TOKEN), channel);

        assertThat(StompHeaderAccessor.wrap(authenticated).getUser().getName())
                .isEqualTo(USER_ID.toString());
    }

    @Test
    void validConnectSetsPrincipalOnTheInboundAccessorSoTheSessionKeepsIt() {
        when(jwtService.isValid(TOKEN)).thenReturn(true);
        when(jwtService.extractUserId(TOKEN)).thenReturn(USER_ID);
        Message<byte[]> connect = connectMessage("Bearer " + TOKEN);

        interceptor.preSend(connect, channel);

        // Spring's STOMP handler reads the user from the original message's accessor after
        // the interceptors run; a principal set only on a copy would be lost for SUBSCRIBE.
        StompHeaderAccessor inbound = MessageHeaderAccessor.getAccessor(connect, StompHeaderAccessor.class);
        assertThat(inbound).isNotNull();
        assertThat(inbound.getUser()).isNotNull();
        assertThat(inbound.getUser().getName()).isEqualTo(USER_ID.toString());
    }

    @Test
    void connectWithoutValidBearerTokenIsRejected() {
        assertThatThrownBy(() -> interceptor.preSend(connectMessage(null), channel))
                .isInstanceOf(MessageDeliveryException.class);
    }

    @Test
    void authenticatedUserCanSubscribeToTheirPrivateTransactionQueue() {
        Message<?> subscribe = subscribeMessage(
                "/user/queue/transactions", USER_ID.toString());

        assertThat(interceptor.preSend(subscribe, channel)).isNotNull();
    }

    @Test
    void anotherUsersPrivateDestinationIsRejected() {
        Message<?> subscribe = subscribeMessage(
                "/user/" + OTHER_USER_ID + "/queue/transactions", USER_ID.toString());

        assertThatThrownBy(() -> interceptor.preSend(subscribe, channel))
                .isInstanceOf(MessageDeliveryException.class);
    }

    @Test
    void accountScopedClientDestinationIsRejected() {
        Message<?> subscribe = subscribeMessage(
                "/user/queue/accounts/60000000-0000-0000-0000-000000000001/transactions",
                USER_ID.toString());

        assertThatThrownBy(() -> interceptor.preSend(subscribe, channel))
                .isInstanceOf(MessageDeliveryException.class);
    }

    private static Message<byte[]> connectMessage(String authorization) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        if (authorization != null) {
            accessor.setNativeHeader("Authorization", authorization);
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static Message<byte[]> subscribeMessage(String destination, String userId) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination(destination);
        accessor.setUser(new UsernamePasswordAuthenticationToken(
                userId, null, AuthorityUtils.NO_AUTHORITIES));
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}