package com.mayank.finflow.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mayank.finflow.metrics.FinFlowMetrics;
import org.apache.kafka.clients.producer.RecordMetadata;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@ConditionalOnProperty(name = "finflow.outbox.publisher.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPublisher {
    private static final Logger logger = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxEventRepository outboxEvents;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String topic;
    private final int batchSize;
    private final Duration acknowledgementTimeout;
    private final FinFlowMetrics metrics;

    public OutboxPublisher(OutboxEventRepository outboxEvents,
                           KafkaTemplate<String, String> kafkaTemplate,
                           ObjectMapper objectMapper,
                           @Value("${finflow.kafka.transaction-topic:transaction-events}") String topic,
                           @Value("${finflow.outbox.publisher.batch-size:100}") int batchSize,
                           @Value("${finflow.outbox.publisher.ack-timeout:5s}") Duration acknowledgementTimeout,
                           FinFlowMetrics metrics) {
        this.outboxEvents = outboxEvents;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.topic = topic;
        this.batchSize = batchSize;
        this.acknowledgementTimeout = acknowledgementTimeout;
        this.metrics = metrics;
    }

    @Scheduled(fixedDelayString = "${finflow.outbox.publisher.poll-interval-ms:1000}")
    @Transactional
    public void publishPendingEvents() {
        List<OutboxEvent> pendingEvents = outboxEvents.findNextPendingBatchForUpdate(batchSize);
        for (OutboxEvent event : pendingEvents) {
            Timer.Sample duration = metrics.startOutboxPublishTimer();
            String status = "failure";
            try {
                OutboxMessage message = new OutboxMessage(
                        event.getId(),
                        event.getAggregateType(),
                        event.getAggregateId(),
                        event.getEventType(),
                        event.getPayload(),
                        event.getCreatedAt()
                );
                String json = objectMapper.writeValueAsString(message);
                SendResult<String, String> result = kafkaTemplate.send(
                                topic, event.getAggregateId().toString(), json)
                        .get(acknowledgementTimeout.toMillis(), TimeUnit.MILLISECONDS);
                RecordMetadata metadata = result.getRecordMetadata();
                event.markPublished(OffsetDateTime.now());
                outboxEvents.save(event);
                metrics.outboxPublished(event.getEventType());
                status = "success";
                logger.info("Published outbox event {} to {}-{} offset {}", event.getId(),
                        metadata.topic(), metadata.partition(), metadata.offset());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                recordFailure(event, exception);
                return;
            } catch (ExecutionException | TimeoutException | JsonProcessingException | RuntimeException exception) {
                recordFailure(event, exception);
            } finally {
                metrics.stopOutboxPublishTimer(duration, status);
            }
        }
    }

    private void recordFailure(OutboxEvent event, Exception exception) {
        event.incrementAttempts();
        outboxEvents.save(event);
        metrics.outboxPublishFailure(event.getEventType());
        logger.warn("Failed to publish outbox event {} (attempt {})", event.getId(), event.getAttempts(), exception);
    }
}