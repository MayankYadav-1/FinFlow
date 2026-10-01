package com.mayank.finflow.websocket;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record TransactionNotification(
        UUID eventId,
        UUID transactionId,
        String eventType,
        BigDecimal amount,
        String currency,
        OffsetDateTime timestamp) {
}