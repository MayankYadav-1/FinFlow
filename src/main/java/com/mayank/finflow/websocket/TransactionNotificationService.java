package com.mayank.finflow.websocket;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mayank.finflow.metrics.FinFlowMetrics;
import com.mayank.finflow.outbox.OutboxMessage;
import com.mayank.finflow.outbox.TransactionEventPayload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

@Service
public class TransactionNotificationService {
    public static final String USER_DESTINATION = "/queue/transactions";

    private final ObjectMapper objectMapper;
    private final SimpMessagingTemplate messagingTemplate;
    private final FinFlowMetrics metrics;

    public TransactionNotificationService(ObjectMapper objectMapper, SimpMessagingTemplate messagingTemplate,
                                          FinFlowMetrics metrics) {
        this.objectMapper = objectMapper;
        this.messagingTemplate = messagingTemplate;
        this.metrics = metrics;
    }

    public void publish(OutboxMessage event) {
        TransactionEventPayload payload;
        try {
            payload = objectMapper.treeToValue(event.payload(), TransactionEventPayload.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Invalid transaction event payload", exception);
        }

        if (payload.eventId() == null || !payload.eventId().equals(event.eventId())
                || payload.userId() == null || payload.transactionId() == null
                || payload.amount() == null || payload.currency() == null || payload.createdAt() == null) {
            throw new IllegalArgumentException("Transaction event is missing notification fields");
        }

        TransactionNotification notification = new TransactionNotification(
                event.eventId(),
                payload.transactionId(),
                event.eventType(),
                payload.amount(),
                payload.currency(),
                payload.createdAt()
        );
        messagingTemplate.convertAndSendToUser(
                payload.userId().toString(), USER_DESTINATION, notification);
        metrics.websocketNotificationSent(event.eventType());
    }
}