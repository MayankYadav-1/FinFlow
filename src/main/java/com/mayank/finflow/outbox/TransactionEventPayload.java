package com.mayank.finflow.outbox;

import com.mayank.finflow.transaction.TransactionType;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record TransactionEventPayload(
        UUID eventId,
        UUID transactionId,
        UUID userId,
        TransactionType transactionType,
        UUID sourceAccountId,
        UUID destinationAccountId,
        BigDecimal amount,
        String currency,
        String reference,
        OffsetDateTime createdAt) {
}