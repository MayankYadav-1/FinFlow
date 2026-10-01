# FinFlow V2 Architecture

```text
Client
  |
  v
Spring Security (JWT)
  |
  +--> Transfer rate-limit interceptor --atomic fixed-window counter--> Redis
  |
  v
REST Controllers
  |
  v
TransactionService (@Transactional)
  |
  +--> PostgreSQL: accounts, transactions, idempotency_keys, audit_logs
  |
  +--> PostgreSQL: outbox_events (same transaction, JSONB payload)
                 |
                 v
       Scheduled OutboxPublisher
       (FOR UPDATE SKIP LOCKED)
                 |
          Kafka acknowledgment
                 v
        Kafka: transaction-events
                 |
                 v
       TransactionEventConsumer
         |                 |
         |                 +--> DefaultErrorHandler retries
         |                              |
         |                         retries exhausted
         |                              v
         |                 Kafka: transaction-events.dlq
         v
       Redis atomic event-ID deduplication
       finflow:event:processed:{eventId}
         |
         v
       TransactionEventProcessor (validated event processing/logging)
         |
         | after successful processing
         v
       TransactionNotificationService
         |
         +--> SimpMessagingTemplate.convertAndSendToUser(userId,
                    "/queue/transactions", notification)
                         |
                         v
              Authenticated STOMP client at /ws
              subscribes only to /user/queue/transactions
```

## Core correctness guarantees

1. PostgreSQL is the source of truth.
2. Transfer mutations happen inside one database transaction.
3. Account rows are locked before balance mutation.
4. Accounts are locked in deterministic order to reduce deadlock risk.
5. Idempotency keys prevent duplicate processing for retried requests.
6. Account ownership is checked before a transfer.
7. Transaction records are immutable business history.
8. Outbox records commit or roll back with their corresponding financial transaction.
9. Kafka delivery is at least once; Redis consumer deduplication prevents repeated event processing while its TTL is valid.
10. Redis stores no financial balance state; PostgreSQL remains authoritative.
11. WebSocket clients authenticate with a JWT in STOMP CONNECT; subscription authorization permits only the caller's user queue.
12. Notifications are sent only after the Kafka consumer's transaction event processing succeeds.

## V4.1 Observability Flow

```text
FinFlow application components
  |  counters, timers, pending-outbox gauge
  v
Micrometer MeterRegistry
  v
Spring Boot Actuator
  |  /actuator/prometheus
  v
Prometheus (scrapes host.docker.internal:8080 every 15s)
  v
Grafana (provisioned Prometheus datasource and FinFlow dashboard)
```

Metric dimensions are limited to low-cardinality operation, status, and normalized event type. The Prometheus scrape endpoint is the only unauthenticated Actuator endpoint added for the local collector; the metrics endpoint and other actuator paths remain authenticated.
