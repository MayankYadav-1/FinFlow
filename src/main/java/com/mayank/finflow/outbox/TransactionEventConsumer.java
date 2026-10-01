package com.mayank.finflow.outbox;

import com.mayank.finflow.websocket.TransactionNotificationService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mayank.finflow.metrics.FinFlowMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class TransactionEventConsumer {
    private static final Logger logger = LoggerFactory.getLogger(TransactionEventConsumer.class);

    private final ObjectMapper objectMapper;
    private final RedisEventDeduplicator deduplicator;
    private final TransactionEventProcessor processor;
    private final TransactionNotificationService notifications;
    private final FinFlowMetrics metrics;

    public TransactionEventConsumer(ObjectMapper objectMapper,
                                    RedisEventDeduplicator deduplicator,
                                    TransactionEventProcessor processor,
                                    TransactionNotificationService notifications,
                                    FinFlowMetrics metrics) {
        this.objectMapper = objectMapper;
        this.deduplicator = deduplicator;
        this.processor = processor;
        this.notifications = notifications;
        this.metrics = metrics;
    }

    @KafkaListener(topics = "${finflow.kafka.transaction-topic}")
    public void consume(String json) {
        String eventType = "unknown";
        try {
            OutboxMessage message;
            try {
                message = objectMapper.readValue(json, OutboxMessage.class);
            } catch (JsonProcessingException exception) {
                throw new IllegalArgumentException("Invalid transaction event JSON", exception);
            }
            eventType = message.eventType();

            if (!deduplicator.processOnce(message.eventId(), () -> {
                processor.process(message);
                notifications.publish(message);
            })) {
                metrics.kafkaDeduplicationHit(message.eventType());
                logger.debug("Ignoring duplicate transaction event {}", message.eventId());
            }
        } catch (RuntimeException exception) {
            metrics.kafkaProcessingFailure(eventType);
            throw exception;
        }
    }
}