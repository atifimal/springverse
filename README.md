# springverse

A reference monorepo that puts many Spring Boot technologies side by side in one small e-commerce system.
Each technology lives where it has a real job to do: PostgreSQL stores orders, Kafka carries order events,
Redis caches products, ClickHouse analyses sales, Keycloak secures the API, Prometheus, Grafana and Jaeger show
what is going on. Every topic has a short page in
[`docs/`](docs) that points at the code.

**Stack:** Java 21 · Spring Boot 4.2 · Spring Cloud 2026.0 (Gateway, Eureka, Config) · Spring Security 7 ·
Spring Kafka 4.2 · Spring Data Redis 4.2 · Redisson 4.8 · ClickHouse JDBC 0.11 · Keycloak 26 · Resilience4j 2.4 ·
OpenTelemetry · Prometheus · Grafana · Jaeger · Testcontainers 2 · Maven multi-module

## Layout

```
springverse/
├── platform/
│   ├── api-gateway/           single entry point: JWT validation, routing via Eureka, Redis rate limiting, circuit breakers
│   ├── discovery-server/      Eureka service registry
│   └── config-server/         Spring Cloud Config, serving config-repo/
├── services/
│   ├── order-service/         PostgreSQL with two datasources, JPA, Flyway, Transactional Outbox → Kafka, resource server
│   ├── notification-service/  Kafka retry topics + DLT, idempotent consumer, JdbcClient, @CircuitBreaker
│   ├── product-service/       Caffeine + Redis two-level cache, Redisson lock, Redis rate limiting, Spring Data JDBC
│   └── analytics-service/     Kafka batch consumer → ClickHouse (MergeTree, materialized views)
├── shared/
│   ├── common-lib/            RFC 9457 error handling (auto-configured), Keycloak role mapping
│   └── event-contracts/       Kafka topic names and event records (sealed interface + Jackson polymorphism)
├── config-repo/               central configuration served by config-server
├── infra/                     docker-compose for local infrastructure, Keycloak realm, Prometheus + Grafana setup
└── docs/                      one page per technology
```

Inside a service, packages are grouped by feature rather than by layer, so a topic can be found in one place:

```
com.springverse.order
├── config/datasource/   both datasource stacks (DataSource → Flyway → JPA → transactions)
├── config/kafka/        topic declaration
├── config/security/     resource server, current user
├── order/               entity, repository, service, controller, DTOs
├── outbox/              outbox table, writer, relay to Kafka, trace hand-over, backlog metric
└── audit/               audit database, filled by a Kafka consumer
```

## Topics

| # | Topic | Where | Docs |
|---|-------|-------|------|
| 1 | Multiple PostgreSQL datasources, Flyway per database | `order-service` | [01](docs/01-multiple-datasources.md) |
| 2 | Kafka: Transactional Outbox, retry topics + DLT, idempotent consumers | `order-service`, `notification-service` | [02](docs/02-kafka-outbox-retry.md) |
| 3 | Caffeine + Redis two-level cache, distributed lock, rate limiting | `product-service` | [03](docs/03-redis-caffeine-cache.md) |
| 4 | ClickHouse batch inserts, MergeTree, materialized views | `analytics-service` | [04](docs/04-clickhouse-analytics.md) |
| 5 | API gateway, Eureka, Config Server, OAuth2/JWT with Keycloak | `platform/*`, `order-service` | [05](docs/05-gateway-discovery-security.md) |
| 6 | Shared error handling via a custom auto-configuration | `common-lib` | see `CommonWebAutoConfiguration` |
| 7 | Resilience4j circuit breakers, OpenTelemetry tracing, Prometheus + Grafana, Testcontainers | all modules | [06](docs/06-observability-resilience.md) |

## Running locally

Requirements: JDK 21+, Docker. Maven comes with the wrapper. Run the commands from the repository root.

```bash
docker compose -f infra/docker-compose.yml up -d            # PostgreSQL, Kafka, Redis, ClickHouse, Keycloak,
                                                             # Prometheus, Grafana, Jaeger + UIs
./mvnw install                                               # build + tests (container tests need Docker)

./mvnw -pl platform/config-server spring-boot:run            # :8888  start these three first (the config
                                                             #        server also serves tracing/metrics settings)
./mvnw -pl platform/discovery-server spring-boot:run         # :8761
./mvnw -pl platform/api-gateway spring-boot:run              # :8080  the entry point for clients

./mvnw -pl services/order-service spring-boot:run            # :8081
./mvnw -pl services/product-service spring-boot:run          # :8082
./mvnw -pl services/notification-service spring-boot:run     # :8083
./mvnw -pl services/analytics-service spring-boot:run        # :8084
```

Get a token (users `alice`/`alice`, `bob`/`bob` are customers, `admin`/`admin` is an admin):

```bash
TOKEN=$(curl -s -d client_id=springverse-cli -d grant_type=password -d username=alice -d password=alice \
  http://localhost:8180/realms/springverse/protocol/openid-connect/token | jq -r .access_token)
curl -H "Authorization: Bearer $TOKEN" localhost:8080/api/orders
```

| Port | What |
|------|------|
| 8080 | **api-gateway**: use this for all API calls |
| 8761 | Eureka dashboard |
| 8888 | config-server |
| 8081–8084 | order, product, notification, analytics services (direct access) |
| 8180 | Keycloak (admin console: admin / admin) |
| 5432 | PostgreSQL (`orders_db`, `audit_db`, `notification_db`, `product_db`; user/password `springverse`) |
| 9092 | Kafka |
| 8090 | Kafka UI |
| 6379 | Redis |
| 5540 | RedisInsight |
| 8123 | ClickHouse HTTP + SQL console at `/play` (`analytics` database, user/password `springverse`) |
| 3000 | Grafana, with the *springverse overview* dashboard |
| 9090 | Prometheus |
| 16686 | Jaeger (traces; OTLP on 4317/4318) |

API through the gateway (`localhost:8080`):

| Endpoint | Who | Description |
|----------|-----|-------------|
| `POST /api/orders` | logged in | Create an order (for yourself; admins may set `customerId`) |
| `GET /api/orders`, `GET /api/orders/{id}` | logged in | Your orders (admins: anyone's, `?customerId=`) |
| `POST /api/orders/{id}/cancel` | logged in | Cancel one of your orders |
| `GET /api/audit?entityId=` | admin | Audit history of an order (second database, filled from Kafka) |
| `GET /api/products/{id}`, `GET /api/products?category=` | anyone | Catalogue (two-level cached) |
| `POST /api/products/{id}/reserve` | customer, admin | Reserve stock under a distributed lock |
| `POST`, `PUT`, `DELETE /api/products/...` | admin | Change the catalogue (cache put / evict) |
| `GET /api/notifications?customerId=` | logged in | Notifications sent (or failed) for a customer |
| `GET /api/analytics/daily-sales`, `/top-products`, `/summary` | admin | Sales analytics from ClickHouse |
| `GET /actuator/health`, `/actuator/info` | anyone | Health; info shows values from the config server |
| `GET /actuator/prometheus` | anyone (scraped by Prometheus) | Metrics; each service has its own on its port |

## Roadmap

1. ✅ Project skeleton, docker-compose, order-service on PostgreSQL
2. ✅ Multiple datasources and Flyway
3. ✅ Kafka: Transactional Outbox in order-service, notification-service with retry topics and DLT
4. ✅ product-service: Caffeine + Redis two-level cache, Redisson lock, rate limiting
5. ✅ analytics-service: Kafka batch consumer, ClickHouse with materialized views
6. ✅ API gateway, Eureka, Config Server, OAuth2/JWT with Keycloak
7. ✅ Observability and resilience: Resilience4j, OpenTelemetry tracing, Prometheus + Grafana, Testcontainers across the services
