package com.mayank.finflow.transaction;

import com.mayank.finflow.account.Account;
import com.mayank.finflow.account.AccountRepository;
import com.mayank.finflow.audit.AuditLog;
import com.mayank.finflow.audit.AuditLogRepository;
import com.mayank.finflow.idempotency.IdempotencyKey;
import com.mayank.finflow.idempotency.IdempotencyKeyRepository;
import com.mayank.finflow.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {
    private static final UUID USER_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_USER_ID = UUID.fromString("10000000-0000-0000-0000-000000000002");
    private static final UUID SOURCE_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID DESTINATION_ID = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final String IDEMPOTENCY_KEY = "unit-transfer-key";
    private static final String REFERENCE = "unit transfer";
    private static final BigDecimal AMOUNT = new BigDecimal("1000.00");

    @Mock
    private AccountRepository accounts;

    @Mock
    private TransactionRepository transactions;

    @Mock
    private IdempotencyKeyRepository idempotencyKeys;

    @Mock
    private AuditLogRepository auditLogs;

    private TransactionService service;
    private Account source;
    private Account destination;

    @BeforeEach
    void setUp() {
        service = new TransactionService(accounts, transactions, idempotencyKeys, auditLogs);
        OffsetDateTime now = OffsetDateTime.now();
        User owner = new User(USER_ID, "owner@example.test", "hash", now);
        source = new Account(SOURCE_ID, owner, "SOURCE-ACCOUNT", "INR",
                new BigDecimal("10000.00"), now);
        destination = new Account(DESTINATION_ID, owner, "DESTINATION-ACCOUNT", "INR",
                BigDecimal.ZERO, now);
    }

    @Test
    void successfulTransferDebitsCreditsAndPersistsTransactionIdempotencyAndAudit() {
        stubAccounts(source, destination);
        when(transactions.save(any(TransactionRecord.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TransactionRecord result = service.transfer(USER_ID, SOURCE_ID, DESTINATION_ID,
                AMOUNT, REFERENCE, IDEMPOTENCY_KEY);

        assertThat(source.getBalance()).isEqualByComparingTo("9000.00");
        assertThat(destination.getBalance()).isEqualByComparingTo("1000.00");
        assertThat(result.getType()).isEqualTo(TransactionType.TRANSFER);
        assertThat(result.getStatus()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(result.getAmount()).isEqualByComparingTo(AMOUNT);

        ArgumentCaptor<TransactionRecord> transactionCaptor = ArgumentCaptor.forClass(TransactionRecord.class);
        verify(transactions).save(transactionCaptor.capture());
        assertThat(transactionCaptor.getValue()).isSameAs(result);
        verify(idempotencyKeys).save(any(IdempotencyKey.class));
        verify(auditLogs).save(any(AuditLog.class));
    }

    @Test
    void insufficientBalanceDoesNotChangeEitherAccountOrPersistRecords() {
        stubAccounts(source, destination);

        assertThatThrownBy(() -> service.transfer(USER_ID, SOURCE_ID, DESTINATION_ID,
                new BigDecimal("20000.00"), REFERENCE, IDEMPOTENCY_KEY))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Insufficient balance");

        assertThat(source.getBalance()).isEqualByComparingTo("10000.00");
        assertThat(destination.getBalance()).isEqualByComparingTo("0.00");
        verifyNoWrites();
    }

    @Test
    void currencyMismatchDoesNotChangeBalancesOrPersistRecords() {
        Account usdDestination = new Account(DESTINATION_ID, destination.getUser(),
                "DESTINATION-ACCOUNT", "USD", BigDecimal.ZERO, OffsetDateTime.now());
        stubAccounts(source, usdDestination);

        assertThatThrownBy(() -> service.transfer(USER_ID, SOURCE_ID, DESTINATION_ID,
                AMOUNT, REFERENCE, IDEMPOTENCY_KEY))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Currency mismatch");

        assertThat(source.getBalance()).isEqualByComparingTo("10000.00");
        assertThat(usdDestination.getBalance()).isEqualByComparingTo("0.00");
        verifyNoWrites();
    }

    @Test
    void sourceAccountMustBelongToRequestingUser() {
        User otherOwner = new User(OTHER_USER_ID, "other@example.test", "hash", OffsetDateTime.now());
        Account foreignSource = new Account(SOURCE_ID, otherOwner, "SOURCE-ACCOUNT", "INR",
                new BigDecimal("10000.00"), OffsetDateTime.now());
        stubAccounts(foreignSource, destination);

        assertThatThrownBy(() -> service.transfer(USER_ID, SOURCE_ID, DESTINATION_ID,
                AMOUNT, REFERENCE, IDEMPOTENCY_KEY))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Source account not found");

        assertThat(foreignSource.getBalance()).isEqualByComparingTo("10000.00");
        assertThat(destination.getBalance()).isEqualByComparingTo("0.00");
        verifyNoWrites();
    }

    @Test
    void matchingIdempotencyRequestReturnsSavedTransactionWithoutRepeatingWrites() {
        TransactionRecord original = new TransactionRecord(UUID.randomUUID(), SOURCE_ID, DESTINATION_ID,
                TransactionType.TRANSFER, TransactionStatus.COMPLETED, AMOUNT, "INR",
                REFERENCE, OffsetDateTime.now());
        IdempotencyKey existingKey = new IdempotencyKey(UUID.randomUUID(), USER_ID, IDEMPOTENCY_KEY,
                requestHash(SOURCE_ID, DESTINATION_ID, AMOUNT, REFERENCE), original.getId(),
                OffsetDateTime.now());
        when(idempotencyKeys.findByUserIdAndIdempotencyKey(USER_ID, IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(existingKey));
        when(transactions.findById(original.getId())).thenReturn(Optional.of(original));

        TransactionRecord replay = service.transfer(USER_ID, SOURCE_ID, DESTINATION_ID,
                AMOUNT, REFERENCE, IDEMPOTENCY_KEY);

        assertThat(replay).isSameAs(original);
        verifyNoInteractions(accounts, auditLogs);
        verify(transactions, never()).save(any(TransactionRecord.class));
        verify(idempotencyKeys, never()).save(any(IdempotencyKey.class));
    }

    @Test
    void reusingIdempotencyKeyForDifferentRequestIsRejected() {
        IdempotencyKey existingKey = new IdempotencyKey(UUID.randomUUID(), USER_ID, IDEMPOTENCY_KEY,
                requestHash(SOURCE_ID, DESTINATION_ID, AMOUNT, REFERENCE), UUID.randomUUID(),
                OffsetDateTime.now());
        when(idempotencyKeys.findByUserIdAndIdempotencyKey(USER_ID, IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(existingKey));

        assertThatThrownBy(() -> service.transfer(USER_ID, SOURCE_ID, DESTINATION_ID,
                new BigDecimal("2000.00"), REFERENCE, IDEMPOTENCY_KEY))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Idempotency key reused with a different request");

        verifyNoInteractions(accounts, transactions, auditLogs);
        verify(idempotencyKeys, never()).save(any(IdempotencyKey.class));
    }

    private void stubAccounts(Account sourceAccount, Account destinationAccount) {
        when(accounts.findByIdForUpdate(SOURCE_ID)).thenReturn(Optional.of(sourceAccount));
        when(accounts.findByIdForUpdate(DESTINATION_ID)).thenReturn(Optional.of(destinationAccount));
    }

    private void verifyNoWrites() {
        verify(transactions, never()).save(any(TransactionRecord.class));
        verify(idempotencyKeys, never()).save(any(IdempotencyKey.class));
        verify(auditLogs, never()).save(any(AuditLog.class));
    }

    private static String requestHash(UUID sourceId, UUID destinationId, BigDecimal amount, String reference) {
        String value = sourceId + "|" + destinationId + "|" + amount + "|" + reference;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }
}