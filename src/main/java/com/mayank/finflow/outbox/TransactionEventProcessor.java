package com.mayank.finflow.outbox;

import com.mayank.finflow.metrics.FinFlowMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class TransactionEventProcessor {
    private static final Logger logger = LoggerFactory.getLogger(TransactionEventProcessor.class);

    private final FinFlowMetrics metrics;

    public TransactionEventProcessor(FinFlowMetrics metrics) {
        this.metrics = metrics;
    }

    public void process(OutboxMessage message) {
        if (message.eventId() == null || message.eventType() == null || message.eventType().isBlank()) {
            throw new IllegalArgumentException("Transaction event is missing its ID or type");
        }
        if (message.payload() == null
                || !message.eventId().toString().equals(message.payload().path("eventId").asText())) {
            throw new IllegalArgumentException("Transaction event payload ID does not match its envelope");
        }

        logger.info("Processed transaction event id={} type={} transactionId={} amount={} currency={}",
                message.eventId(), message.eventType(), message.payload().path("transactionId").asText(),
                message.payload().path("amount").asText(), message.payload().path("currency").asText());
        metrics.kafkaEventProcessed(message.eventType());
    }
}