package com.mayank.finflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mayank.finflow.account.Account;
import com.mayank.finflow.account.AccountRepository;
import com.mayank.finflow.account.AccountService;
import com.mayank.finflow.idempotency.IdempotencyKeyRepository;
import com.mayank.finflow.outbox.OutboxEvent;
import com.mayank.finflow.outbox.OutboxEventRepository;
import com.mayank.finflow.outbox.OutboxEventStatus;
import com.mayank.finflow.outbox.OutboxMessage;
import com.mayank.finflow.outbox.RedisEventDeduplicator;
import com.mayank.finflow.outbox.TransactionEventConsumer;
import com.mayank.finflow.outbox.TransactionEventProcessor;
import io.micrometer.core.instrument.MeterRegistry;
import com.mayank.finflow.ratelimit.RedisTransferRateLimiter;
import com.mayank.finflow.transaction.TransferController;
import com.mayank.finflow.transaction.TransactionRecord;
import com.mayank.finflow.transaction.TransactionRepository;
import com.mayank.finflow.transaction.TransactionService;
import com.mayank.finflow.transaction.TransactionStatus;
import com.mayank.finflow.transaction.TransactionType;
import com.mayank.finflow.user.User;
import com.mayank.finflow.user.UserRepository;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import io.micrometer.core.instrument.MeterRegistry;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "finflow.outbox.publisher.enabled=false",
    "finflow.rate-limit.transfer.max-requests=2",
    "finflow.rate-limit.transfer.window=1m"
})
@AutoConfigureMockMvc
@AutoConfigureObservability
@Testcontainers
class FinFlowIntegrationTest {
    private static final String TRANSACTION_TOPIC = "transaction-events";
    private static final String DEAD_LETTER_TOPIC = "transaction-events.dlq";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17")
            .withDatabaseName("finflow_test")
            .withUsername("finflow_test")
            .withPassword("finflow_test");

    @Container
    private static final KafkaContainer KAFKA = new KafkaContainer(
        DockerImageName.parse("apache/kafka-native:3.8.0"));

    @Container
    private static final GenericContainer<?> REDIS = new GenericContainer<>(
        DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.kafka.consumer.bootstrap-servers", KAFKA::getBootstrapServers);
    registry.add("spring.kafka.consumer.group-id", () -> "finflow-integration-consumer");
    registry.add("spring.data.redis.host", REDIS::getHost);
    registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    registry.add("finflow.kafka.transaction-topic", () -> TRANSACTION_TOPIC);
    registry.add("finflow.kafka.dead-letter-topic", () -> DEAD_LETTER_TOPIC);
    registry.add("finflow.kafka.retry.initial-interval", () -> "100ms");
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
    private OutboxEventRepository outboxEvents;

    @Autowired
    private TransactionEventConsumer eventConsumer;

    @Autowired
    private RedisEventDeduplicator eventDeduplicator;

    @Autowired
    private RedisTransferRateLimiter transferRateLimiter;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private TransactionEventProcessor eventProcessor;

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

        List<OutboxEvent> events = outboxEvents.findByAggregateIdOrderByCreatedAtAsc(transaction.getId());
        assertThat(events).hasSize(1);
        OutboxEvent event = events.get(0);
        assertThat(event.getId()).isEqualTo(UUID.fromString(event.getPayload().get("eventId").asText()));
        assertThat(event.getEventType()).isEqualTo("TRANSACTION_TRANSFERRED");
        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(event.getPayload().get("transactionId").asText()).isEqualTo(transaction.getId().toString());
        }

        @Test
        void depositPersistsOutboxEventInPostgres() {
        TransactionRecord deposit = transactionService.deposit(owner.getId(), destination.getId(),
            new BigDecimal("250.00"));

        assertThat(balance(destination.getId())).isEqualByComparingTo("250.00");
        List<OutboxEvent> events = outboxEvents.findByAggregateIdOrderByCreatedAtAsc(deposit.getId());
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getEventType()).isEqualTo("TRANSACTION_DEPOSITED");
        assertThat(events.get(0).getPayload().get("eventId").asText())
            .isEqualTo(events.get(0).getId().toString());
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
        assertThat(outboxEvents.findByAggregateIdOrderByCreatedAtAsc(original.getId())).hasSize(1);
    }

    @Test
    void insufficientBalanceLeavesBothBalancesAndRecordsUnchanged() {
        String key = "insufficient-" + UUID.randomUUID();
        long outboxCountBefore = outboxEvents.count();

        assertThatThrownBy(() -> transfer(key, new BigDecimal("20000.00"), "too much"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Insufficient balance");

        assertThat(balance(source.getId())).isEqualByComparingTo("10000.00");
        assertThat(balance(destination.getId())).isEqualByComparingTo("0.00");
        assertThat(transferCount()).isZero();
        assertThat(idempotencyKeys.findByUserIdAndIdempotencyKey(owner.getId(), key)).isEmpty();
        assertThat(outboxEvents.count()).isEqualTo(outboxCountBefore);
    }

    @Test
    void transactionRollbackRestoresBalancesAndRemovesPendingRecords() {
        String key = "rollback-" + UUID.randomUUID();
        long outboxCountBefore = outboxEvents.count();
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> transactionTemplate.execute(status -> {
            transfer(key, new BigDecimal("1000.00"), "force rollback");
            throw new ForcedRollbackException();
        })).isInstanceOf(ForcedRollbackException.class);

        assertThat(balance(source.getId())).isEqualByComparingTo("10000.00");
        assertThat(balance(destination.getId())).isEqualByComparingTo("0.00");
        assertThat(transferCount()).isZero();
        assertThat(idempotencyKeys.findByUserIdAndIdempotencyKey(owner.getId(), key)).isEmpty();
        assertThat(outboxEvents.count()).isEqualTo(outboxCountBefore);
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

    @Test
    void duplicateEventDeliveryIsIgnoredByRedisDeduplication() throws Exception {
        UUID eventId = UUID.randomUUID();
        OutboxMessage message = eventMessage(eventId);
        String json = objectMapper.writeValueAsString(message);
        double dedupHitsBefore = metricCounter("finflow.kafka.events", "event_type",
            "TRANSACTION_TRANSFERRED", "status", "deduplication_hit");

        eventConsumer.consume(json);
        eventConsumer.consume(json);

        verify(eventProcessor, times(1)).process(any(OutboxMessage.class));
        assertThat(eventDeduplicator.hasProcessed(eventId)).isTrue();
        assertThat(metricCounter("finflow.kafka.events", "event_type", "TRANSACTION_TRANSFERRED",
            "status", "deduplication_hit")).isEqualTo(dedupHitsBefore + 1.0);
    }

    @Test
    void kafkaConsumerRetriesFailedProcessing() throws Exception {
        UUID eventId = UUID.randomUUID();
        AtomicInteger attempts = new AtomicInteger();
        double failuresBefore = metricCounter("finflow.kafka.events", "event_type",
            "TRANSACTION_TRANSFERRED", "status", "processing_failure");
        doAnswer(invocation -> {
            if (attempts.incrementAndGet() < 3) {
                throw new IllegalStateException("temporary processing failure");
            }
            return null;
        }).when(eventProcessor).process(any(OutboxMessage.class));

        kafkaTemplate.send(TRANSACTION_TOPIC, eventId.toString(),
                objectMapper.writeValueAsString(eventMessage(eventId))).get(10, TimeUnit.SECONDS);

        await().atMost(java.time.Duration.ofSeconds(10))
                .untilAsserted(() -> {
                    assertThat(attempts.get()).isEqualTo(3);
                    assertThat(eventDeduplicator.hasProcessed(eventId)).isTrue();
                });
        assertThat(metricCounter("finflow.kafka.events", "event_type", "TRANSACTION_TRANSFERRED",
            "status", "processing_failure")).isEqualTo(failuresBefore + 2.0);
    }

    @Test
    void exhaustedConsumerRetriesPublishToDeadLetterTopic() throws Exception {
        UUID eventId = UUID.randomUUID();
        AtomicInteger attempts = new AtomicInteger();
        double failuresBefore = metricCounter("finflow.kafka.events", "event_type",
            "TRANSACTION_TRANSFERRED", "status", "processing_failure");
        doAnswer(invocation -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("permanent processing failure");
        }).when(eventProcessor).process(any(OutboxMessage.class));

        Properties properties = new Properties();
        properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        properties.put(ConsumerConfig.GROUP_ID_CONFIG, "finflow-dlq-reader-" + UUID.randomUUID());
        properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        properties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());

        try (KafkaConsumer<String, String> deadLetterConsumer = new KafkaConsumer<>(properties)) {
            deadLetterConsumer.subscribe(List.of(DEAD_LETTER_TOPIC));
            kafkaTemplate.send(TRANSACTION_TOPIC, eventId.toString(),
                    objectMapper.writeValueAsString(eventMessage(eventId))).get(10, TimeUnit.SECONDS);

            await().atMost(java.time.Duration.ofSeconds(15)).pollInterval(java.time.Duration.ofMillis(100))
                    .until(() -> {
                        var records = deadLetterConsumer.poll(java.time.Duration.ofMillis(100));
                        for (var record : records.records(DEAD_LETTER_TOPIC)) {
                            if (eventId.toString().equals(record.key())) {
                                return true;
                            }
                        }
                        return false;
                    });
        }

        assertThat(attempts.get()).isEqualTo(3);
        assertThat(eventDeduplicator.hasProcessed(eventId)).isFalse();
        assertThat(metricCounter("finflow.kafka.events", "event_type", "TRANSACTION_TRANSFERRED",
            "status", "processing_failure")).isEqualTo(failuresBefore + 3.0);
    }

    @Test
    void transferRateLimitAllowsRequestsUpToLimitAndRejectsTheNextRequest() throws Exception {
        TransferController.TransferRequest request = new TransferController.TransferRequest(
                source.getId(), destination.getId(), new BigDecimal("100.00"), "rate limit test");
        String body = objectMapper.writeValueAsString(request);
        double rejectionsBefore = metricCounter("finflow.rate_limit.rejections",
            "operation", "transfer", "status", "rejected");

        for (int index = 0; index < 2; index++) {
            mockMvc.perform(post("/api/transfers")
                            .with(user(owner.getId().toString()))
                            .header("Idempotency-Key", "rate-limit-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isCreated());
        }

        mockMvc.perform(post("/api/transfers")
                        .with(user(owner.getId().toString()))
                        .header("Idempotency-Key", "rate-limit-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().json("{\"error\":\"Transfer rate limit exceeded\"}"));

        assertThat(balance(source.getId())).isEqualByComparingTo("9800.00");
        assertThat(balance(destination.getId())).isEqualByComparingTo("200.00");
        assertThat(metricCounter("finflow.rate_limit.rejections", "operation", "transfer",
                "status", "rejected")).isEqualTo(rejectionsBefore + 1.0);
    }

    @Test
    void prometheusActuatorEndpointExposesFinFlowMetrics() throws Exception {
        String exposition = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(exposition).contains("finflow_outbox_pending");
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

    private double metricCounter(String name, String... tags) {
        var counter = meterRegistry.find(name).tags(tags).counter();
        return counter == null ? 0.0 : counter.count();
    }

            private OutboxMessage eventMessage(UUID eventId) {
                UUID transactionId = UUID.randomUUID();
                OffsetDateTime transactionTime = OffsetDateTime.now();
            JsonNode payload = objectMapper.createObjectNode()
                .put("eventId", eventId.toString())
                    .put("transactionId", transactionId.toString())
                    .put("userId", owner.getId().toString())
                    .put("transactionType", TransactionType.TRANSFER.name())
                    .put("sourceAccountId", source.getId().toString())
                    .put("destinationAccountId", destination.getId().toString())
                .put("amount", "100.00")
                    .put("currency", "INR")
                    .put("reference", "integration event")
                    .put("createdAt", transactionTime.toString());
                return new OutboxMessage(eventId, "TRANSACTION", transactionId,
                    "TRANSACTION_TRANSFERRED", payload, transactionTime);
            }

    private static String accountNumber() {
        return "FF" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
    }

    private static final class ForcedRollbackException extends RuntimeException {
    }
}