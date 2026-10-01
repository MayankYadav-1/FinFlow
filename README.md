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
- Database migrations
- Integration testing
- API documentation

## Stack

- Java 21
- Spring Boot
- Spring Security + JWT
- PostgreSQL
- Spring Data JPA / Hibernate
- Flyway
- Maven
- Docker Compose
- JUnit / Spring Boot Test
- Spring Actuator

## Run

### 1. Start PostgreSQL

```bash
docker compose up -d
```

### 2. Start the API

```bash
mvn spring-boot:run
```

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

## Initial API flow

1. `POST /api/auth/register`
2. `POST /api/auth/login`
3. Copy the JWT.
4. Use `Authorization: Bearer <token>`.
5. `POST /api/accounts`
6. `POST /api/accounts/{id}/deposit`
7. Transfer between two accounts with:
   - `POST /api/transfers`
   - `Idempotency-Key: <unique-key>`
8. View transactions with `GET /api/transactions`

## Important design rule

The database is the source of truth.

Redis/Kafka will be added in later milestones rather than being added just to increase the technology list.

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

### Phase 4 — Deployment
- Docker image
- CI/CD
- Optional cloud deployment

## Portfolio rule

Do not describe a feature on the resume until you can explain:
- why it exists,
- how it works,
- what can fail,
- how it is tested.
