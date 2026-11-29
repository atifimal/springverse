# ClickHouse: analytics from the event stream

**Service:** `analytics-service` (port 8084) · **Schema:** [`clickhouse/schema.sql`](../services/analytics-service/src/main/resources/clickhouse/schema.sql)

## Why a second kind of database

| | PostgreSQL (OLTP) | ClickHouse (OLAP) |
|---|---|---|
| Typical query | one order by id, change one row | revenue per day over millions of rows |
| Storage | row by row | column by column, heavily compressed |
| Updates | cheap, transactional | rare and expensive; data is appended |
| Transactions | yes | no multi-statement transactions |

A query like "sum of `total_amount` per day" reads two columns and skips everything else. That is why
column stores answer it fast.

## The flow

```
order-events (Kafka) ──► OrderEventsBatchListener ──► ClickHouseWriter ──► order_events   ─┬─► daily_sales_mv ─► daily_sales
   group "analytics-service"   one poll = one batch      one INSERT per table   order_items     │   (materialized view)
                                                                                                 │
                                         AnalyticsController ◄── AnalyticsRepository ◄───────────┘
```

`analytics-service` is the third consumer group on `order-events`. Because a new group starts from the
beginning of the topic (`auto-offset-reset: earliest`), the analytics database can be rebuilt at any time
from the full event history: drop the tables, reset the group's offsets, restart.

## 1. Ingestion in batches

[`OrderEventsBatchListener`](../services/analytics-service/src/main/java/com/springverse/analytics/ingest/OrderEventsBatchListener.java)
is a batch listener (`spring.kafka.listener.type: batch`). It receives up to 1000 records per poll, and the
broker waits up to 500 ms for at least 64 KB (`fetch-min-size`, `fetch-max-wait`), so batches are large
rather than frequent.

[`ClickHouseWriter`](../services/analytics-service/src/main/java/com/springverse/analytics/ingest/ClickHouseWriter.java)
uses `JdbcTemplate.batchUpdate`. The JDBC v2 driver turns the batch into a single
`INSERT ... VALUES (...), (...), ...`.

**Why that matters:** every INSERT creates a new *part* on disk, and background merges combine parts.
Thousands of small inserts per second create parts faster than they can be merged, and ClickHouse starts
refusing inserts ("too many parts"). Rule of thumb: fewer, bigger inserts. If the client cannot batch,
ClickHouse's `async_insert` setting buffers on the server side.

**Errors:** [`IngestErrorHandlingConfig`](../services/analytics-service/src/main/java/com/springverse/analytics/ingest/IngestErrorHandlingConfig.java)
retries a failed batch forever (1 s, 2 s, … up to 30 s). Compare notification-service, which sends failing
records to a DLT. There, one bad record should not block the others. Here the usual failure is "ClickHouse
is down", which affects every record, and skipping records would leave permanent gaps in the statistics.
Kafka keeps the backlog until ClickHouse is back. An unreadable record (bad JSON) is logged and skipped.

## 2. Table design

**`order_events`**: one row per event.
- `ENGINE = ReplacingMergeTree(ingested_at)`: rows with the same sort key are collapsed during merges.
  The key contains `event_id`, so a Kafka redelivery does not end up counted twice. Merges happen
  *eventually*, so exact queries add **`FINAL`** to deduplicate at read time.
- `ORDER BY (event_type, toDate(occurred_at), event_id)`: the on-disk sort order and the sparse primary
  index. Columns you filter on come first.
- `PARTITION BY toYYYYMM(occurred_at)`: one directory per month. Date-range queries skip whole partitions,
  and old months can be dropped instantly.
- `TTL ... + INTERVAL 2 YEAR`: old rows are deleted in the background.
- `LowCardinality(String)` for `event_type`: dictionary encoding for columns with few distinct values.
- `Decimal(12, 2)` for money, `DateTime64(3, 'UTC')` for timestamps. No `Nullable`: a cancellation stores
  `total_amount = 0`, because `Nullable` columns cost extra storage and speed.

**`order_items`**: order lines flattened out of `OrderCreated`, for per-product questions. Analytical
tables are wide and flat, avoiding joins at query time. `revenue` is a `MATERIALIZED` column: ClickHouse
computes `quantity * unit_price` on insert and stores it.

**`daily_sales` + `daily_sales_mv`**: pre-aggregated per day.
- A ClickHouse **materialized view** is an *insert trigger*. Every block inserted into `order_events` goes
  through the view's `SELECT`, and the result is inserted into `daily_sales`. The dashboard query then reads
  a few rows per day instead of every event.
- `AggregatingMergeTree` merges rows of the same day. `SimpleAggregateFunction(sum, …)` columns are summed.
  `AggregateFunction(uniq, String)` holds a *partial state* (an approximate distinct-count sketch), written
  with `uniqStateIf` and read with `uniqMerge`. Distinct counts cannot be added up, the states can.
- Queries still `GROUP BY day`, because unmerged rows of the same day can coexist.
- **Caveat:** the view sees every insert, duplicates included. The raw table removes duplicates later,
  but the view has already counted them. So the view's figures can overcount slightly after a redelivery,
  while `/summary` (raw table + `FINAL`) is exact. This is the general trade-off of at-least-once delivery
  combined with incremental aggregation.

## 3. Queries

[`AnalyticsRepository`](../services/analytics-service/src/main/java/com/springverse/analytics/query/AnalyticsRepository.java):

| Endpoint | Reads from | Technique |
|---|---|---|
| `GET /api/analytics/daily-sales?days=30` | `daily_sales` | pre-aggregated data, `sum` + `uniqMerge` |
| `GET /api/analytics/top-products?days=30&limit=10` | `order_items FINAL` | `NOT IN (subquery)` to exclude cancelled orders, `uniqExact` |
| `GET /api/analytics/summary?days=30` | `order_events FINAL` | `-If` combinators: several filtered aggregates in one pass |

## 4. ClickHouse from Spring

- Ordinary JDBC: Hikari pool, `JdbcTemplate`, `spring.sql.init` for the schema. Driver:
  `com.clickhouse:jdbc-v2`, over HTTP (port 8123).
- **No JPA**: entity tracking, dirty checking and transactions assume an OLTP database.
- **No `@Transactional`**: there are no transactions to manage.
- The schema script is idempotent (`IF NOT EXISTS`). Changing existing tables needs `ALTER` statements;
  Flyway supports ClickHouse through a community plugin.

## 5. Tests

| Test | Needs Docker | Covers |
|---|---|---|
| [`OrderEventRowsTest`](../services/analytics-service/src/test/java/com/springverse/analytics/ingest/OrderEventRowsTest.java) | no | events → rows |
| [`IngestionWithoutClickHouseTest`](../services/analytics-service/src/test/java/com/springverse/analytics/IngestionWithoutClickHouseTest.java) | no | batch listener on an embedded broker, skipping a bad record, REST layer and validation (ClickHouse mocked) |
| [`ClickHouseIntegrationTest`](../services/analytics-service/src/test/java/com/springverse/analytics/ClickHouseIntegrationTest.java) | yes | schema, inserts, materialized view, `FINAL` deduplication, the queries |

## Try it

> Since phase 6, order-service requires a Keycloak access token. Get one and call through the gateway as shown
> in [05 – Gateway and security](05-gateway-discovery-security.md#try-it), or add `-H "Authorization: Bearer $TOKEN"`
> to the order-service calls below.

```bash
docker compose -f infra/docker-compose.yml up -d
./mvnw install -DskipTests
./mvnw -pl services/order-service spring-boot:run       # produces events
./mvnw -pl services/analytics-service spring-boot:run   # :8084

for i in $(seq 1 20); do
  curl -s -X POST localhost:8081/api/orders -H 'Content-Type: application/json' \
    -d "{\"customerId\":\"c$((i % 5))\",\"items\":[{\"productId\":\"KB-001\",\"quantity\":$((i % 3 + 1)),\"unitPrice\":89.90}]}" > /dev/null
done
curl "localhost:8084/api/analytics/summary"
curl "localhost:8084/api/analytics/daily-sales"
curl "localhost:8084/api/analytics/top-products"
```

Explore the data in ClickHouse's SQL console at http://localhost:8123/play, for example
`SELECT * FROM order_events` or `SELECT partition, rows, active FROM system.parts WHERE table = 'order_events'`.
