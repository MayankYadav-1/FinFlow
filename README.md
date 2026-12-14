# FinFlow

FinFlow is an **enterprise-style simulated transaction processing backend** built with Java and Spring Boot.

It does **not** move real money. It simulates accounts and transfers so we can study the engineering problems behind reliable financial systems.

## Engineering problems

- Authentication and authorization
- ACID database transactions
- Concurrent balance updates
- Idempotent transfer requests
- Immutable transaction records
- Audit logging
- Transactional outbox and Kafka event delivery
- Redis consumer deduplication and transfer rate limiting
- Database migrations
- Integration testing
- API documentation

## Stack

- Java 21
- Spring Boot
- Spring Security + JWT
- PostgreSQL
- Kafka
- Redis
- Spring WebSocket / STOMP
- Spring Data JPA / Hibernate
- Flyway
- Maven
- Docker Compose
- JUnit / Spring Boot Test
- Spring Actuator
- React + TypeScript (Vite) frontend

## Run

### 1. Start infrastructure

```bash
docker compose up -d
```

Compose starts PostgreSQL on `localhost:5434`, Kafka on `localhost:9092`, and Redis on `localhost:6379`.

### 2. Start the API locally

```bash
mvn spring-boot:run
```

The application accepts `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `KAFKA_BOOTSTRAP_SERVERS`, `REDIS_HOST`, and `REDIS_PORT` environment overrides. PostgreSQL remains the source of truth for balances and transactions.

API base URL:

```text
http://localhost:8080
```

Swagger UI:

```text
http://localhost:8080/swagger-ui/index.html
```

Actuator:

```text
http://localhost:8080/actuator/health
```

### 3. Start the web app

```bash
cd frontend
npm install
npm run dev
```

Open `http://localhost:5173`. The Vite dev server forwards `/api` and `/ws` to the API on port 8080, so no CORS setup is needed. Set `FINFLOW_API_URL` if the API runs somewhere else.

## Web app

![Accounts dashboard with live Kafka events](docs/screenshots/accounts.png)

![Transfer replayed five times with the same Idempotency-Key: one transaction, one balance change](docs/screenshots/transfer.png)

The `frontend/` folder is a React + TypeScript app built with Vite. It talks only to the REST and WebSocket APIs above.

- **Sign up / log in:** calls `/api/auth/register` and `/api/auth/login` and keeps the JWT in session storage for the browser tab.
- **Accounts:** lists your accounts with balances (`GET /api/accounts`) and opens new ones.
- **Account page:** deposits and the latest 50 transactions, with incoming amounts in green and outgoing in red.
- **Transfer:** sends `POST /api/transfers` with an `Idempotency-Key` generated in the browser. After a transfer, "Send again with the same key" replays the exact request, and the page shows that the backend returns the original transaction ID while the balance changes only once.
- **Live events:** connects to `/ws` over STOMP with the JWT in the `CONNECT` frame, subscribes to `/user/queue/transactions`, drops duplicate events by `eventId`, and refreshes balances when an event arrives.
- Rate-limit (429) and expired-token responses show a clear message; an expired token logs the user out.

## Initial API flow

1. `POST /api/auth/register`
2. `POST /api/auth/login`
3. Copy the JWT.
4. Use `Authorization: Bearer <token>`.
5. `POST /api/accounts` (open an account), `GET /api/accounts` (list your accounts)
6. `POST /api/accounts/{id}/deposit`
7. Transfer between two accounts with:
   - `POST /api/transfers`
   - `Idempotency-Key: <unique-key>`
8. View an account's latest 50 transactions with `GET /api/transactions/account/{accountId}`

## Important design rule

The database is the source of truth.

## V2 Reliability

### Transactional outbox

Deposits and transfers write their transaction record, audit record, and JSONB outbox event in the same PostgreSQL transaction as the account balance changes. A scheduled publisher claims pending rows with `FOR UPDATE SKIP LOCKED`, sends them to Kafka, and marks them published only after Kafka acknowledges the send.

This is **at-least-once delivery**, not exactly-once delivery. If the application stops after Kafka accepts an event but before PostgreSQL commits its published status, the event can be sent again. Consumers must therefore be idempotent.

### Kafka topics and retries

- `transaction-events`: transaction event stream
- `transaction-events.dlq`: events whose consumer processing failed after the configured retries

The consumer uses Spring Kafka's error handler for two retries after the initial attempt. Failed handling leaves the Redis deduplication claim available for retry; events recovered after retries are exhausted are published to the DLQ.

### Redis responsibilities

Redis is used only for consumer event deduplication and transfer API rate-limit counters. Deduplication uses an atomic claim keyed by `finflow:event:processed:{eventId}` with a configurable TTL. Transfer requests use an atomic Redis fixed-window counter keyed by authenticated user ID; the defaults allow 30 requests per minute. `TRANSFER_RATE_LIMIT_MAX_REQUESTS` and `TRANSFER_RATE_LIMIT_WINDOW` configure that limit. Redis never stores account balances or replaces PostgreSQL financial state.

## Tests

Run the full suite (Docker is required for Testcontainers):

```bash
mvn clean test
```

Run focused transaction, outbox, Kafka, and Redis tests:

```bash
mvn -Dtest=TransactionServiceTest,FinFlowIntegrationTest,OutboxPublisherTest test
```

## V3.1 Real-Time Notifications

Clients connect to the WebSocket/STOMP endpoint at `/ws`. They authenticate in the STOMP `CONNECT` frame with `Authorization: Bearer <token>` and subscribe to `/user/queue/transactions`. The server derives the user destination from the verified JWT subject; clients cannot select another user's destination. `WEBSOCKET_ALLOWED_ORIGINS` configures permitted browser origins.

Notifications are emitted only after a Kafka transaction event passes the existing consumer processing and Redis deduplication step. Each notification contains `eventId`, `transactionId`, `eventType`, `amount`, `currency`, and `timestamp`. Delivery remains at-least-once, so clients can use `eventId` to ignore a duplicate notification after a process failure.

## V4.1 Observability

Micrometer instruments transaction, outbox, Kafka, Redis rate-limit, and WebSocket operations. Spring Boot Actuator exposes the Prometheus scrape at `http://localhost:8080/actuator/prometheus`; `/actuator/health`, `/actuator/info`, and `/actuator/metrics` are also available to authenticated callers. Only the scrape endpoint is permitted without an application token, and metric labels are limited to fixed operation, status, and event-type values.

Start the local observability services after starting FinFlow on port 8080:

```bash
docker compose up -d prometheus grafana
```

Prometheus is available at `http://localhost:9090`; Grafana is at `http://localhost:3000` (first login uses Grafana's local default `admin` credentials and prompts for a password change). Prometheus scrapes `host.docker.internal:8080/actuator/prometheus` every 15 seconds. The provisioned `FinFlow V4 Operations` dashboard is available in Grafana.

Important metrics:

- `finflow_transfers_total`: transfer attempts, successes, and failures by status.
- `finflow_transfer_duration_seconds`: transfer call duration by result status.
- `finflow_deposits_total`: successful deposit operations.
- `finflow_outbox_events_total` and `finflow_outbox_pending`: outbox creation/publication results and current backlog.
- `finflow_kafka_events_total`: processed, failed, and duplicate event counts.
- `finflow_rate_limit_rejections_total`: transfer requests rejected by the distributed limit.
- `finflow_websocket_notifications_total`: notifications sent to authenticated users.

No user, account, transaction, idempotency, or token identifiers are metric labels.

## Roadmap

### Phase 1 — Core correctness
- Auth
- Accounts
- Deposits
- Transfers
- Idempotency
- Transactions
- Audit logs

### Phase 2 — Production reliability
- Redis rate limiting
- Kafka
- Transactional Outbox
- Retry / DLQ
- Notification consumer

### Phase 3 — Testing and observability
- Testcontainers
- Concurrent transfer tests
- Micrometer metrics
- Prometheus/Grafana
- Load testing

### Phase 4 — Frontend
- React web app for login, accounts, deposits, transfers and live notifications

### Phase 5 — Deployment
- Docker image
- CI/CD
- Optional cloud deployment

## Portfolio rule

Do not describe a feature on the resume until you can explain:
- why it exists,
- how it works,
- what can fail,
- how it is tested.
