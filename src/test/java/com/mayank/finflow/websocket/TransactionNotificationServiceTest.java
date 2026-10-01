package com.mayank.finflow.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mayank.finflow.metrics.FinFlowMetrics;
import com.mayank.finflow.outbox.OutboxEventRepository;
import com.mayank.finflow.outbox.OutboxMessage;
import com.mayank.finflow.outbox.TransactionEventPayload;
import com.mayank.finflow.transaction.TransactionType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class TransactionNotificationServiceTest {
    private static final UUID EVENT_ID = UUID.fromString("70000000-0000-0000-0000-000000000001");
    private static final UUID TRANSACTION_ID = UUID.fromString("70000000-0000-0000-0000-000000000002");
    private static final UUID USER_ID = UUID.fromString("70000000-0000-0000-0000-000000000003");

    @Mock
    private SimpMessagingTemplate messagingTemplate;

    private ObjectMapper objectMapper;
    private SimpleMeterRegistry meterRegistry;
    private TransactionNotificationService service;
    private OutboxMessage event;
    private OffsetDateTime transactionTime;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        meterRegistry = new SimpleMeterRegistry();
        service = new TransactionNotificationService(objectMapper, messagingTemplate,
            new FinFlowMetrics(meterRegistry, mock(OutboxEventRepository.class)));
        transactionTime = OffsetDateTime.parse("2026-10-01T12:00:00Z");
        TransactionEventPayload payload = new TransactionEventPayload(
                EVENT_ID, TRANSACTION_ID, USER_ID, TransactionType.TRANSFER,
                UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("125.50"),
                "INR", "websocket test", transactionTime);
        event = new OutboxMessage(EVENT_ID, "TRANSACTION", TRANSACTION_ID,
                "TRANSACTION_TRANSFERRED", objectMapper.valueToTree(payload), transactionTime);
    }

    @Test
    void convertsTransactionEventIntoNotificationFields() {
        service.publish(event);

        ArgumentCaptor<Object> notificationCaptor = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate).convertAndSendToUser(
                eq(USER_ID.toString()), eq(TransactionNotificationService.USER_DESTINATION),
                notificationCaptor.capture());

        TransactionNotification notification = (TransactionNotification) notificationCaptor.getValue();
        assertThat(notification.eventId()).isEqualTo(EVENT_ID);
        assertThat(notification.transactionId()).isEqualTo(TRANSACTION_ID);
        assertThat(notification.eventType()).isEqualTo("TRANSACTION_TRANSFERRED");
        assertThat(notification.amount()).isEqualByComparingTo("125.50");
        assertThat(notification.currency()).isEqualTo("INR");
        assertThat(notification.timestamp()).isEqualTo(transactionTime);
        assertThat(meterRegistry.get("finflow.websocket.notifications")
            .tags("event_type", "TRANSACTION_TRANSFERRED", "status", "sent")
            .counter().count()).isEqualTo(1.0);
    }

    @Test
    void selectsPrivateDestinationFromEventOwnerNotAggregateId() {
        service.publish(event);

        verify(messagingTemplate).convertAndSendToUser(
                eq(USER_ID.toString()), eq("/queue/transactions"),
                org.mockito.ArgumentMatchers.any(TransactionNotification.class));
    }
}