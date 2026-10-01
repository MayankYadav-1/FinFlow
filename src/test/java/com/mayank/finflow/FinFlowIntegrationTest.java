package com.mayank.finflow;

import com.mayank.finflow.account.Account;
import com.mayank.finflow.account.AccountRepository;
import com.mayank.finflow.account.AccountService;
import com.mayank.finflow.idempotency.IdempotencyKeyRepository;
import com.mayank.finflow.transaction.TransactionRecord;
import com.mayank.finflow.transaction.TransactionRepository;
import com.mayank.finflow.transaction.TransactionService;
import com.mayank.finflow.transaction.TransactionStatus;
import com.mayank.finflow.transaction.TransactionType;
import com.mayank.finflow.user.User;
import com.mayank.finflow.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Testcontainers
class FinFlowIntegrationTest {
    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17")
            .withDatabaseName("finflow_test")
            .withUsername("finflow_test")
            .withPassword("finflow_test");

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private TransactionService transactionService;

    @Autowired
    private AccountService accountService;

    @Autowired
    private UserRepository users;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private TransactionRepository transactions;

    @Autowired
    private IdempotencyKeyRepository idempotencyKeys;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private User owner;
    private Account source;
    private Account destination;

    @BeforeEach
    void createIsolatedFixture() {
        OffsetDateTime now = OffsetDateTime.now();
        owner = users.saveAndFlush(new User(UUID.randomUUID(),
                "owner-" + UUID.randomUUID() + "@example.test", "test-hash", now));
        source = accounts.saveAndFlush(new Account(UUID.randomUUID(), owner, accountNumber(), "INR",
                new BigDecimal("10000.00"), now));
        destination = accounts.saveAndFlush(new Account(UUID.randomUUID(), owner, accountNumber(), "INR",
                BigDecimal.ZERO, now));
    }

    @Test
    void successfulTransferPersistsBothBalancesAndTransactionRecord() {
        TransactionRecord transaction = transfer("success-" + UUID.randomUUID(),
                new BigDecimal("1000.00"), "successful transfer");

        assertThat(balance(source.getId())).isEqualByComparingTo("9000.00");
        assertThat(balance(destination.getId())).isEqualByComparingTo("1000.00");

        TransactionRecord persisted = transactions.findById(transaction.getId()).orElseThrow();
        assertThat(persisted.getSourceAccountId()).isEqualTo(source.getId());
        assertThat(persisted.getDestinationAccountId()).isEqualTo(destination.getId());
        assertThat(persisted.getType()).isEqualTo(TransactionType.TRANSFER);
        assertThat(persisted.getStatus()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(persisted.getAmount()).isEqualByComparingTo("1000.00");
    }

    @Test
    void retryWithSameKeyReturnsSameTransactionWithoutSecondDebitOrRecord() {
        String key = "replay-" + UUID.randomUUID();
        TransactionRecord original = transfer(key, new BigDecimal("1000.00"), "same request");

        TransactionRecord replay = transfer(key, new BigDecimal("1000.00"), "same request");

        assertThat(replay.getId()).isEqualTo(original.getId());
        assertThat(balance(source.getId())).isEqualByComparingTo("9000.00");
        assertThat(balance(destination.getId())).isEqualByComparingTo("1000.00");
        assertThat(transferCount()).isEqualTo(1);
    }

    @Test
    void insufficientBalanceLeavesBothBalancesAndRecordsUnchanged() {
        String key = "insufficient-" + UUID.randomUUID();

        assertThatThrownBy(() -> transfer(key, new BigDecimal("20000.00"), "too much"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Insufficient balance");

        assertThat(balance(source.getId())).isEqualByComparingTo("10000.00");
        assertThat(balance(destination.getId())).isEqualByComparingTo("0.00");
        assertThat(transferCount()).isZero();
        assertThat(idempotencyKeys.findByUserIdAndIdempotencyKey(owner.getId(), key)).isEmpty();
    }

    @Test
    void transactionRollbackRestoresBalancesAndRemovesPendingRecords() {
        String key = "rollback-" + UUID.randomUUID();
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> transactionTemplate.execute(status -> {
            transfer(key, new BigDecimal("1000.00"), "force rollback");
            throw new ForcedRollbackException();
        })).isInstanceOf(ForcedRollbackException.class);

        assertThat(balance(source.getId())).isEqualByComparingTo("10000.00");
        assertThat(balance(destination.getId())).isEqualByComparingTo("0.00");
        assertThat(transferCount()).isZero();
        assertThat(idempotencyKeys.findByUserIdAndIdempotencyKey(owner.getId(), key)).isEmpty();
    }

    @Test
    void accountAndTransferOperationsEnforceSourceOwnership() {
        User otherUser = users.saveAndFlush(new User(UUID.randomUUID(),
                "other-" + UUID.randomUUID() + "@example.test", "test-hash", OffsetDateTime.now()));

        assertThat(accountService.getOwned(owner.getId(), source.getId()).getId()).isEqualTo(source.getId());
        assertThatThrownBy(() -> accountService.getOwned(otherUser.getId(), source.getId()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Account not found");
        assertThatThrownBy(() -> transactionService.transfer(otherUser.getId(), source.getId(),
                destination.getId(), new BigDecimal("100.00"), "foreign source", "owner-" + UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Source account not found");

        assertThat(balance(source.getId())).isEqualByComparingTo("10000.00");
        assertThat(balance(destination.getId())).isEqualByComparingTo("0.00");
        assertThat(transferCount()).isZero();
    }

    @Test
    void concurrentOppositeDirectionTransfersPreserveBalances() throws Exception {
        int transfers = 12;
        BigDecimal amount = new BigDecimal("100.00");
        transactionService.deposit(owner.getId(), destination.getId(), new BigDecimal("10000.00"));
        BigDecimal sourceStartingBalance = balance(source.getId());
        BigDecimal destinationStartingBalance = balance(destination.getId());
        assertThat(sourceStartingBalance).isEqualByComparingTo("10000.00");
        assertThat(destinationStartingBalance).isEqualByComparingTo("10000.00");

        ExecutorService executor = Executors.newFixedThreadPool(transfers);
        CountDownLatch ready = new CountDownLatch(transfers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<TransactionRecord>> results = new ArrayList<>();

        try {
            for (int index = 0; index < transfers; index++) {
                int transferNumber = index;
                results.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out waiting to start concurrent transfer");
                    }

                    boolean forward = transferNumber % 2 == 0;
                    UUID sourceId = forward ? source.getId() : destination.getId();
                    UUID destinationId = forward ? destination.getId() : source.getId();
                    return transactionService.transfer(owner.getId(), sourceId, destinationId, amount,
                            "concurrent transfer " + transferNumber, "concurrent-" + UUID.randomUUID());
                }));
            }

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<TransactionRecord> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS).getStatus()).isEqualTo(TransactionStatus.COMPLETED);
            }
        } finally {
            start.countDown();
            executor.shutdownNow();
        }

        assertThat(balance(source.getId())).isEqualByComparingTo(sourceStartingBalance);
        assertThat(balance(destination.getId())).isEqualByComparingTo(destinationStartingBalance);
        assertThat(transferCount()).isEqualTo(transfers);
    }

    private TransactionRecord transfer(String key, BigDecimal amount, String reference) {
        return transactionService.transfer(owner.getId(), source.getId(), destination.getId(),
                amount, reference, key);
    }

    private BigDecimal balance(UUID accountId) {
        return accounts.findById(accountId).orElseThrow().getBalance();
    }

    private long transferCount() {
        return transactions.findAll().stream()
                .filter(transaction -> transaction.getType() == TransactionType.TRANSFER)
                .filter(transaction -> (source.getId().equals(transaction.getSourceAccountId())
                        && destination.getId().equals(transaction.getDestinationAccountId()))
                        || (destination.getId().equals(transaction.getSourceAccountId())
                        && source.getId().equals(transaction.getDestinationAccountId())))
                .count();
    }

    private static String accountNumber() {
        return "FF" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static final class ForcedRollbackException extends RuntimeException {
    }
}