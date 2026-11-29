# Multiple PostgreSQL datasources

**Service:** `order-service` · **Code:** [`config/datasource`](../services/order-service/src/main/java/com/springverse/order/config/datasource)

## What it shows

`order-service` talks to two separate databases on the same PostgreSQL server:

| Database   | Holds                    | Repositories package          | Migrations                  |
|------------|--------------------------|-------------------------------|-----------------------------|
| `orders_db` | `orders`, `order_items`, `outbox_events` | `com.springverse.order.order`, `.outbox` | `db/migration/orders` |
| `audit_db`  | `audit_log`             | `com.springverse.order.audit` | `db/migration/audit`        |

Spring Boot auto-configures exactly one datasource. As soon as there are two, each one needs its own stack:

```
DataSource  →  Flyway  →  EntityManagerFactory  →  TransactionManager
```

## How it is wired

1. **DataSource.** `@ConfigurationProperties("app.datasource.orders")` on a `HikariDataSource` bean binds
   `jdbc-url`, `username`, `maximum-pool-size` and so on directly onto Hikari. Each database gets its own pool.
2. **Flyway.** One `Flyway` bean per datasource, each with its own migration folder. Plain `flyway-core` is
   used instead of the Boot starter, because the starter only migrates the primary datasource.
3. **EntityManagerFactory.** Built from a shared helper (`JpaSupport`) with `packagesToScan` pointing at that
   database's entities. It takes the `Flyway` bean as a parameter so migrations always run before Hibernate
   validates the schema.
4. **Repositories.** `@EnableJpaRepositories(basePackages = ..., entityManagerFactoryRef = ...,
   transactionManagerRef = ...)` decides which database a repository talks to. The package is the switch.
5. **`@Primary`.** The orders beans are primary, so a plain `@Transactional` means "orders". Audit code
   names its transaction manager: `@Transactional(transactionManager = AuditDataSourceConfig.TRANSACTION_MANAGER)`.

## Things to notice

- **No shared transaction.** A transaction belongs to one transaction manager, so one database. Writing to
  both databases in one method gives two independent transactions that can disagree. Spanning both would
  need XA/2PC, which is usually avoided. The first version of `OrderService` wrote audit entries directly and
  had exactly this gap. It now publishes events through the Transactional Outbox and the audit database is
  filled by a Kafka consumer. See [02 – Kafka](02-kafka-outbox-retry.md).
- **The outbox table is in `orders_db`,** next to the orders, because it has to share their transaction.
- **Health.** `/actuator/health` reports both pools under `db` (`ordersDataSource`, `auditDataSource`).
- **Test.** [`MultiDataSourceIntegrationTest`](../services/order-service/src/test/java/com/springverse/order/MultiDataSourceIntegrationTest.java)
  starts one PostgreSQL container per datasource and checks that each table exists only in its own database.

## Try it

> Since phase 6, order-service requires a Keycloak access token. Get one and call through the gateway as shown
> in [05 – Gateway and security](05-gateway-discovery-security.md#try-it), or add `-H "Authorization: Bearer $TOKEN"`
> to the order-service calls below.

```bash
docker compose -f infra/docker-compose.yml up -d
./mvnw install -DskipTests
./mvnw -pl services/order-service spring-boot:run

curl -X POST localhost:8081/api/orders -H 'Content-Type: application/json' \
  -d '{"customerId":"c1","items":[{"productId":"p1","quantity":2,"unitPrice":5.50}]}'
curl "localhost:8081/api/audit?entityId=<order-id>"
```
