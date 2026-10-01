package com.mayank.finflow.transaction;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mayank.finflow.account.*;
import com.mayank.finflow.audit.*;
import com.mayank.finflow.idempotency.*;
import com.mayank.finflow.metrics.FinFlowMetrics;
import com.mayank.finflow.outbox.OutboxEvent;
import com.mayank.finflow.outbox.OutboxEventRepository;
import com.mayank.finflow.outbox.TransactionEventPayload;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class TransactionService {
    private final AccountRepository accounts;
    private final TransactionRepository transactions;
    private final IdempotencyKeyRepository idempotencyKeys;
    private final AuditLogRepository auditLogs;
    private final OutboxEventRepository outboxEvents;
    private final ObjectMapper objectMapper;
    private final FinFlowMetrics metrics;

    public TransactionService(AccountRepository accounts,
                              TransactionRepository transactions,
                              IdempotencyKeyRepository idempotencyKeys,
                              AuditLogRepository auditLogs,
                              OutboxEventRepository outboxEvents,
                              ObjectMapper objectMapper,
                              FinFlowMetrics metrics) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.idempotencyKeys = idempotencyKeys;
        this.auditLogs = auditLogs;
        this.outboxEvents = outboxEvents;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    @Transactional
    public TransactionRecord deposit(UUID userId, UUID accountId, BigDecimal amount) {
        validateAmount(amount);

        Account account = accounts.findByIdForUpdate(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found"));

        if (!account.getUser().getId().equals(userId)) {
            throw new IllegalArgumentException("Account not found");
        }

        account.credit(amount);

        TransactionRecord tx = new TransactionRecord(
                UUID.randomUUID(), null, accountId, TransactionType.DEPOSIT,
                TransactionStatus.COMPLETED, amount, account.getCurrency(),
                "SIMULATED_DEPOSIT", OffsetDateTime.now()
        );

        TransactionRecord saved = transactions.save(tx);
        auditLogs.save(new AuditLog(UUID.randomUUID(), userId, "ACCOUNT_DEPOSIT",
                "TRANSACTION", saved.getId(), "Simulated deposit", OffsetDateTime.now()));
        saveOutboxEvent(userId, saved);
        metrics.depositSuccess();
        return saved;
    }

    @Transactional
    public TransactionRecord transfer(UUID userId, UUID sourceId, UUID destinationId,
                                      BigDecimal amount, String reference,
                                      String idempotencyKey) {
        Timer.Sample duration = metrics.startTransferTimer();
        metrics.transferAttempt();
        String result = "failure";
        try {
            TransactionRecord transaction = executeTransfer(userId, sourceId, destinationId,
                    amount, reference, idempotencyKey);
            metrics.transferSuccess();
            result = "success";
            return transaction;
        } catch (RuntimeException exception) {
            metrics.transferFailure();
            throw exception;
        } finally {
            metrics.stopTransferTimer(duration, result);
        }
    }

    private TransactionRecord executeTransfer(UUID userId, UUID sourceId, UUID destinationId,
                                              BigDecimal amount, String reference,
                                              String idempotencyKey) {
        validateAmount(amount);

        String hash = sha256(sourceId + "|" + destinationId + "|" + amount + "|" + reference);
        var existing = idempotencyKeys.findByUserIdAndIdempotencyKey(userId, idempotencyKey);

        if (existing.isPresent()) {
            if (!existing.get().getRequestHash().equals(hash)) {
                throw new IllegalArgumentException("Idempotency key reused with a different request");
            }
            return transactions.findById(existing.get().getTransactionId())
                    .orElseThrow(() -> new IllegalStateException("Stored transaction not found"));
        }

        // Deterministic lock order prevents a simple transfer deadlock:
        // always lock the account with the smaller UUID first.
        UUID first = sourceId.toString().compareTo(destinationId.toString()) < 0 ? sourceId : destinationId;
        UUID second = first.equals(sourceId) ? destinationId : sourceId;

        Account firstAccount = accounts.findByIdForUpdate(first)
                .orElseThrow(() -> new IllegalArgumentException("Account not found"));
        Account secondAccount = accounts.findByIdForUpdate(second)
                .orElseThrow(() -> new IllegalArgumentException("Account not found"));

        Account source = sourceId.equals(firstAccount.getId()) ? firstAccount : secondAccount;
        Account destination = destinationId.equals(firstAccount.getId()) ? firstAccount : secondAccount;

        if (!source.getUser().getId().equals(userId)) {
            throw new IllegalArgumentException("Source account not found");
        }

        if (!source.getCurrency().equals(destination.getCurrency())) {
            throw new IllegalArgumentException("Currency mismatch");
        }

        source.debit(amount);
        destination.credit(amount);

        TransactionRecord tx = transactions.save(new TransactionRecord(
                UUID.randomUUID(), sourceId, destinationId, TransactionType.TRANSFER,
                TransactionStatus.COMPLETED, amount, source.getCurrency(),
                reference, OffsetDateTime.now()
        ));

        idempotencyKeys.save(new IdempotencyKey(
                UUID.randomUUID(), userId, idempotencyKey, hash, tx.getId(), OffsetDateTime.now()
        ));

        auditLogs.save(new AuditLog(UUID.randomUUID(), userId, "TRANSFER_COMPLETED",
                "TRANSACTION", tx.getId(), reference, OffsetDateTime.now()));
        saveOutboxEvent(userId, tx);

        return tx;
    }

    private void saveOutboxEvent(UUID userId, TransactionRecord transaction) {
        UUID eventId = UUID.randomUUID();
        String eventType = switch (transaction.getType()) {
            case DEPOSIT -> "TRANSACTION_DEPOSITED";
            case TRANSFER -> "TRANSACTION_TRANSFERRED";
        };
        TransactionEventPayload payload = new TransactionEventPayload(
                eventId,
                transaction.getId(),
                userId,
                transaction.getType(),
                transaction.getSourceAccountId(),
                transaction.getDestinationAccountId(),
                transaction.getAmount(),
                transaction.getCurrency(),
                transaction.getReference(),
                transaction.getCreatedAt()
        );
        outboxEvents.save(new OutboxEvent(
                eventId,
                "TRANSACTION",
                transaction.getId(),
                eventType,
                objectMapper.valueToTree(payload),
                OffsetDateTime.now()
        ));
            metrics.outboxCreated(eventType);
    }

    private void validateAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2) {
            throw new IllegalArgumentException("Amount must be positive with at most 2 decimal places");
        }
    }

    private String sha256(String input) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256")
                            .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("Unable to hash request", e);
        }
    }
}
