# FinFlow Architecture

```text
Client
  |
  v
REST API / Spring Security
  |
  v
Controller
  |
  v
Service Layer
  |
  +----------------------+
  |                      |
  v                      v
PostgreSQL            Audit Log
  |
  +--> users
  +--> accounts
  +--> transactions
  +--> idempotency_keys

Later:
PostgreSQL Outbox -> Kafka -> Notification / Analytics Consumers
                           |
                           v
                         Redis
```

## Core correctness guarantees

1. PostgreSQL is the source of truth.
2. Transfer mutations happen inside one database transaction.
3. Account rows are locked before balance mutation.
4. Accounts are locked in deterministic order to reduce deadlock risk.
5. Idempotency keys prevent duplicate processing for retried requests.
6. Account ownership is checked before a transfer.
7. Transaction records are immutable business history.
