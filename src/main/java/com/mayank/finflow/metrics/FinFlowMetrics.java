package com.mayank.finflow.metrics;

import com.mayank.finflow.outbox.OutboxEventRepository;
import com.mayank.finflow.outbox.OutboxEventStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

@Component
public class FinFlowMetrics {
    private final MeterRegistry registry;

    public FinFlowMetrics(MeterRegistry registry, OutboxEventRepository outboxEvents) {
        this.registry = registry;
        Gauge.builder("finflow.outbox.pending", outboxEvents,
                        repository -> repository.countByStatus(OutboxEventStatus.PENDING))
                .description("Number of transaction outbox events awaiting publication")
                .register(registry);
    }

    public Timer.Sample startTransferTimer() {
        return Timer.start(registry);
    }

    public void transferAttempt() {
        increment("finflow.transfers", "operation", "transfer", "status", "attempt");
    }

    public void transferSuccess() {
        increment("finflow.transfers", "operation", "transfer", "status", "success");
    }

    public void transferFailure() {
        increment("finflow.transfers", "operation", "transfer", "status", "failure");
    }

    public void stopTransferTimer(Timer.Sample sample, String status) {
        sample.stop(Timer.builder("finflow.transfer.duration")
                .description("Duration of a transfer service call")
                .tag("operation", "transfer")
                .tag("status", status)
                .register(registry));
    }

    public void depositSuccess() {
        increment("finflow.deposits", "operation", "deposit", "status", "success");
    }

    public void outboxCreated(String eventType) {
        increment("finflow.outbox.events", "event_type", safeEventType(eventType), "status", "created");
    }

    public void outboxPublished(String eventType) {
        increment("finflow.outbox.events", "event_type", safeEventType(eventType), "status", "published");
    }

    public void outboxPublishFailure(String eventType) {
        increment("finflow.outbox.events", "event_type", safeEventType(eventType), "status", "publish_failure");
    }

    public Timer.Sample startOutboxPublishTimer() {
        return Timer.start(registry);
    }

    public void stopOutboxPublishTimer(Timer.Sample sample, String status) {
        sample.stop(Timer.builder("finflow.outbox.publish.duration")
                .tag("operation", "outbox_publish")
                .tag("status", status)
                .register(registry));
    }

    public void kafkaEventProcessed(String eventType) {
        increment("finflow.kafka.events", "event_type", safeEventType(eventType), "status", "processed");
    }

    public void kafkaProcessingFailure(String eventType) {
        increment("finflow.kafka.events", "event_type", safeEventType(eventType), "status", "processing_failure");
    }

    public void kafkaDeduplicationHit(String eventType) {
        increment("finflow.kafka.events", "event_type", safeEventType(eventType), "status", "deduplication_hit");
    }

    public void transferRateLimitRejected() {
        increment("finflow.rate_limit.rejections", "operation", "transfer", "status", "rejected");
    }

    public void websocketNotificationSent(String eventType) {
        increment("finflow.websocket.notifications", "event_type", safeEventType(eventType), "status", "sent");
    }

    private void increment(String name, String... tags) {
        Counter.builder(name).tags(tags).register(registry).increment();
    }

    private static String safeEventType(String eventType) {
        if ("TRANSACTION_TRANSFERRED".equals(eventType)
                || "TRANSACTION_DEPOSITED".equals(eventType)) {
            return eventType;
        }
        return "unknown";
    }
}