# springverse

A reference monorepo that puts many Spring Boot technologies side by side in one small e-commerce system.
Each technology lives where it has a real job to do: PostgreSQL stores orders, Kafka carries order events,
Redis caches products, ClickHouse analyses sales. Every topic has a short page in [`docs/`](docs) that points
at the code.

**Stack:** Java 21 · Spring Boot 4.2 · Spring Cloud 2026.0 · Spring Kafka 4.2 · Maven multi-module

## Layout

```
springverse/
├── platform/                  (planned) api-gateway, discovery-server, config-server
├── services/
│   ├── order-service/         PostgreSQL with two datasources, JPA, Flyway, Transactional Outbox → Kafka
│   ├── notification-service/  Kafka retry topics + DLT, idempotent consumer, JdbcClient
│   ├── product-service/       (planned) Redis + Caffeine two-level cache
│   └── analytics-service/     (planned) Kafka consumer + ClickHouse
├── shared/
│   ├── common-lib/            RFC 9457 error handling, auto-configured into every service
│   └── event-contracts/       Kafka topic names and event records (sealed interface + Jackson polymorphism)
├── infra/                     docker-compose for local infrastructure
└── docs/                      one page per technology
```

Inside a service, packages are grouped by feature rather than by layer, so a topic can be found in one place:

```
com.springverse.order
├── config/datasource/   both datasource stacks (DataSource → Flyway → JPA → transactions)
├── config/kafka/        topic declaration
├── order/               entity, repository, service, controller, DTOs
├── outbox/              outbox table, writer, relay to Kafka
└── audit/               audit database, filled by a Kafka consumer
```

## Topics

| # | Topic | Where | Docs |
|---|-------|-------|------|
| 1 | Multiple PostgreSQL datasources, Flyway per database | `order-service` | [01](docs/01-multiple-datasources.md) |
| 2 | Kafka: Transactional Outbox, retry topics + DLT, idempotent consumers | `order-service`, `notification-service` | [02](docs/02-kafka-outbox-retry.md) |
| 3 | Shared error handling via a custom auto-configuration | `common-lib` | see `CommonWebAutoConfiguration` |
| 4 | Redis + Caffeine two-level cache, distributed lock | planned | |
| 5 | ClickHouse batch inserts, MergeTree, materialized views | planned | |
| 6 | Gateway, Eureka, Config Server, OAuth2 with Keycloak | planned | |
| 7 | Resilience4j, OpenTelemetry tracing, Prometheus + Grafana | planned | |

## Running locally

Requirements: JDK 21+, Docker. Maven comes with the wrapper.

```bash
docker compose -f infra/docker-compose.yml up -d          # PostgreSQL, Kafka, Kafka UI
./mvnw install                                             # build + tests (PostgreSQL tests need Docker)
./mvnw -pl services/order-service spring-boot:run          # :8081
./mvnw -pl services/notification-service spring-boot:run   # :8083
```

| Port | What |
|------|------|
| 8081 | order-service |
| 8083 | notification-service |
| 5432 | PostgreSQL (`orders_db`, `audit_db`, `notification_db`; user/password `springverse`) |
| 9092 | Kafka |
| 8090 | Kafka UI |

| Endpoint | Description |
|----------|-------------|
| `POST :8081/api/orders` | Create an order |
| `GET :8081/api/orders/{id}` | Get an order |
| `GET :8081/api/orders?customerId=` | A customer's orders |
| `POST :8081/api/orders/{id}/cancel` | Cancel an order |
| `GET :8081/api/audit?entityId=` | Audit history of an order (second database, filled from Kafka) |
| `GET :8083/api/notifications?customerId=` | Notifications sent (or failed) for a customer |
| `GET /actuator/health` | Health on every service |

## Roadmap

1. ✅ Project skeleton, docker-compose, order-service on PostgreSQL
2. ✅ Multiple datasources and Flyway
3. ✅ Kafka: Transactional Outbox in order-service, notification-service with retry topics and DLT
4. product-service: Redis and Caffeine
5. analytics-service: ClickHouse
6. Gateway, Eureka, security
7. Observability and Testcontainers across all services
