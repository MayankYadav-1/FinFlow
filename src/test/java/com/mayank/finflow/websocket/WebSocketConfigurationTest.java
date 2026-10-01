package com.mayank.finflow.websocket;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "finflow.outbox.publisher.enabled=false"
})
class WebSocketConfigurationTest {
    @Autowired
    private ApplicationContext context;

    @Test
    void websocketBrokerConfigurationLoads() {
        assertThat(context.getBean(SimpMessagingTemplate.class)).isNotNull();
        assertThat(context.getBean(WebSocketJwtChannelInterceptor.class)).isNotNull();
    }
}