# springverse

A reference monorepo that puts many Spring Boot technologies side by side in one small e-commerce system.
Each technology lives where it has a real job to do: PostgreSQL stores orders, Kafka carries order events,
Redis caches products, ClickHouse analyses sales. Every topic has a short page in [`docs/`](docs) that points
at the code.

**Stack:** Java 21 · Spring Boot 4.2 · Spring Cloud 2026.0 · Maven multi-module

## Layout

```
springverse/
├── platform/                  (planned) api-gateway, discovery-server, config-server
├── services/
│   ├── order-service/         PostgreSQL with two datasources, JPA, Flyway
│   ├── product-service/       (planned) Redis + Caffeine two-level cache
│   ├── analytics-service/     (planned) Kafka consumer + ClickHouse
│   └── notification-service/  (planned) Kafka retry topics and DLT
├── shared/
│   ├── common-lib/            RFC 9457 error handling, auto-configured into every service
│   └── event-contracts/       (planned) Kafka event schemas
├── infra/                     docker-compose for local infrastructure
└── docs/                      one page per technology
```

Inside a service, packages are grouped by feature rather than by layer, so a topic can be found in one place:

```
com.springverse.order
├── config/datasource/   both datasource stacks (DataSource → Flyway → JPA → transactions)
├── order/               entity, repository, service, controller, DTOs
└── audit/               the same for the audit database
```

## Topics

| # | Topic | Where | Docs |
|---|-------|-------|------|
| 1 | Multiple PostgreSQL datasources, Flyway per database | `order-service` | [01](docs/01-multiple-datasources.md) |
| 2 | Shared error handling via a custom auto-configuration | `common-lib` | see `CommonWebAutoConfiguration` |
| 3 | Kafka, Transactional Outbox, retry topics + DLT | planned | |
| 4 | Redis + Caffeine two-level cache, distributed lock | planned | |
| 5 | ClickHouse batch inserts, MergeTree, materialized views | planned | |
| 6 | Gateway, Eureka, Config Server, OAuth2 with Keycloak | planned | |
| 7 | Resilience4j, OpenTelemetry tracing, Prometheus + Grafana | planned | |

## Running locally

Requirements: JDK 21+, Docker. Maven comes with the wrapper.

```bash
docker compose -f infra/docker-compose.yml up -d     # PostgreSQL with orders_db and audit_db
./mvnw verify                                         # build + tests (integration tests need Docker)
./mvnw -pl services/order-service -am spring-boot:run # order-service on :8081
```

| Endpoint | Description |
|----------|-------------|
| `POST /api/orders` | Create an order |
| `GET /api/orders/{id}` | Get an order |
| `GET /api/orders?customerId=` | A customer's orders |
| `POST /api/orders/{id}/cancel` | Cancel an order |
| `GET /api/audit?entityId=` | Audit history of an order (read from the second database) |
| `GET /actuator/health` | Health, including both datasources |

## Roadmap

1. ✅ Project skeleton, docker-compose, order-service on PostgreSQL
2. ✅ Multiple datasources and Flyway
3. Kafka: Transactional Outbox in order-service, notification-service
4. product-service: Redis and Caffeine
5. analytics-service: ClickHouse
6. Gateway, Eureka, security
7. Observability and Testcontainers across all services
