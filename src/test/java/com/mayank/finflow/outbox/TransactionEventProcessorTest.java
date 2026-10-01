package com.mayank.finflow.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mayank.finflow.metrics.FinFlowMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class TransactionEventProcessorTest {
    private static final UUID EVENT_ID = UUID.fromString("80000000-0000-0000-0000-000000000001");

    private SimpleMeterRegistry meterRegistry;
    private TransactionEventProcessor processor;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        FinFlowMetrics metrics = new FinFlowMetrics(meterRegistry, mock(OutboxEventRepository.class));
        processor = new TransactionEventProcessor(metrics);
    }

    @Test
    void successfulProcessingIncrementsLowCardinalityEventMetric() {
        OutboxMessage message = new OutboxMessage(
                EVENT_ID,
                "TRANSACTION",
                UUID.randomUUID(),
                "TRANSACTION_TRANSFERRED",
                new ObjectMapper().createObjectNode().put("eventId", EVENT_ID.toString()),
                OffsetDateTime.now()
        );

        processor.process(message);

        assertThat(meterRegistry.get("finflow.kafka.events")
                .tags("event_type", "TRANSACTION_TRANSFERRED", "status", "processed")
                .counter().count()).isEqualTo(1.0);
    }
}