package com.mayank.finflow.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mayank.finflow.metrics.FinFlowMetrics;
import org.apache.kafka.clients.producer.RecordMetadata;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxPublisherTest {
    private static final String TOPIC = "transaction-events";
    private static final UUID EVENT_ID = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID AGGREGATE_ID = UUID.fromString("40000000-0000-0000-0000-000000000001");

    @Mock
    private OutboxEventRepository outboxEvents;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private ObjectMapper objectMapper;
        private SimpleMeterRegistry meterRegistry;
    private OutboxPublisher publisher;
    private OutboxEvent event;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        meterRegistry = new SimpleMeterRegistry();
        publisher = new OutboxPublisher(outboxEvents, kafkaTemplate, objectMapper,
                TOPIC, 10, Duration.ofSeconds(1), new FinFlowMetrics(meterRegistry, outboxEvents));
        event = new OutboxEvent(EVENT_ID, "TRANSACTION", AGGREGATE_ID,
                "TRANSACTION_TRANSFERRED", objectMapper.createObjectNode().put("eventId", EVENT_ID.toString()),
                OffsetDateTime.now());
        when(outboxEvents.findNextPendingBatchForUpdate(10)).thenReturn(List.of(event));
    }

    @Test
    void publishesEventAndMarksItPublishedAfterBrokerAcknowledgement() throws Exception {
        RecordMetadata metadata = new RecordMetadata(
                new org.apache.kafka.common.TopicPartition(TOPIC, 0), 0, 0, 0L, 0, 0);
        SendResult<String, String> sendResult = new SendResult<>(null, metadata);
        when(kafkaTemplate.send(eq(TOPIC), eq(AGGREGATE_ID.toString()), anyString()))
                .thenReturn(CompletableFuture.completedFuture(sendResult));

        publisher.publishPendingEvents();

        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.PUBLISHED);
        assertThat(event.getPublishedAt()).isNotNull();
        assertThat(event.getAttempts()).isZero();
        assertThat(counter("published")).isEqualTo(1.0);
        assertThat(meterRegistry.get("finflow.outbox.publish.duration").tag("status", "success")
                .timer().count()).isEqualTo(1);
        ArgumentCaptor<String> messageCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq(TOPIC), eq(AGGREGATE_ID.toString()), messageCaptor.capture());
        assertThat(objectMapper.readTree(messageCaptor.getValue()).get("eventId").asText())
                .isEqualTo(EVENT_ID.toString());
        verify(outboxEvents).save(event);
    }

    @Test
    void failedPublicationLeavesEventPendingAndIncrementsAttempts() {
        CompletableFuture<SendResult<String, String>> failedSend = new CompletableFuture<>();
        failedSend.completeExceptionally(new IllegalStateException("broker unavailable"));
        when(kafkaTemplate.send(eq(TOPIC), eq(AGGREGATE_ID.toString()), anyString()))
                .thenReturn(failedSend);

        publisher.publishPendingEvents();

        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(event.getPublishedAt()).isNull();
        assertThat(event.getAttempts()).isEqualTo(1);
        assertThat(counter("publish_failure")).isEqualTo(1.0);
        assertThat(meterRegistry.get("finflow.outbox.publish.duration").tag("status", "failure")
                .timer().count()).isEqualTo(1);
        verify(outboxEvents).save(event);
    }

        private double counter(String status) {
                return meterRegistry.get("finflow.outbox.events")
                                .tags("event_type", "TRANSACTION_TRANSFERRED", "status", status)
                                .counter().count();
        }
}