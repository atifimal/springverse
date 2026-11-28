-- ClickHouse schema, applied on startup by spring.sql.init. Every statement is idempotent (IF NOT EXISTS),
-- which is enough for a demo. Changing an existing table needs ALTER statements and a migration tool;
-- Flyway supports ClickHouse through a community plugin.

-- 1. Raw events: one row per Kafka event.
--
-- MergeTree basics:
--   ORDER BY     the sort order on disk and the sparse primary index. Put the columns you filter on first.
--   PARTITION BY one directory per month. Old months can be dropped in one go, and queries on a date range
--                skip whole partitions.
--   TTL          rows older than two years are deleted in the background.
--   LowCardinality(String)  dictionary-encodes a column with few distinct values (here: two event types).
--
-- ReplacingMergeTree: Kafka delivers at least once, so the same event can be inserted twice. Rows with the same
-- ORDER BY key (which includes event_id) are collapsed during background merges, keeping the latest
-- ingested_at. Merges happen "eventually", so exact queries add FINAL to deduplicate at read time.
CREATE TABLE IF NOT EXISTS order_events
(
    event_id     UUID,
    event_type   LowCardinality(String),
    order_id     UUID,
    customer_id  String,
    total_amount Decimal(12, 2),
    item_count   UInt32,
    occurred_at  DateTime64(3, 'UTC'),
    ingested_at  DateTime64(3, 'UTC') DEFAULT now64(3)
)
ENGINE = ReplacingMergeTree(ingested_at)
PARTITION BY toYYYYMM(occurred_at)
ORDER BY (event_type, toDate(occurred_at), event_id)
TTL toDateTime(occurred_at) + INTERVAL 2 YEAR;

-- 2. Order lines, flattened out of OrderCreated events: one row per item, for per-product questions.
--    revenue is a MATERIALIZED column: computed by ClickHouse on insert and stored, never sent by the client.
--    It is not returned by SELECT *, only when named.
CREATE TABLE IF NOT EXISTS order_items
(
    event_id    UUID,
    line_no     UInt16,
    order_id    UUID,
    customer_id String,
    product_id  LowCardinality(String),
    quantity    UInt32,
    unit_price  Decimal(12, 2),
    revenue     Decimal(18, 2) MATERIALIZED quantity * unit_price,
    occurred_at DateTime64(3, 'UTC')
)
ENGINE = ReplacingMergeTree
PARTITION BY toYYYYMM(occurred_at)
ORDER BY (product_id, toDate(occurred_at), event_id, line_no);

-- 3. Daily totals, kept up to date by a materialized view.
--
-- A ClickHouse materialized view is an insert trigger: each block inserted into order_events is run through
-- the view's SELECT and the result is inserted into daily_sales. AggregatingMergeTree then merges rows with
-- the same day in the background.
--   SimpleAggregateFunction(sum, ...)  plain values that are summed when rows merge.
--   AggregateFunction(uniq, String)    a partial state (a HyperLogLog-like sketch), written with uniqState and
--                                      read with uniqMerge. Distinct counts cannot simply be added up.
-- Queries must still GROUP BY day and aggregate, because unmerged rows for the same day can coexist.
--
-- Caveat: the view sees every insert, including duplicates from Kafka redeliveries, which the raw table only
-- removes later. Its totals can overcount slightly; the exact numbers come from the raw table with FINAL.
CREATE TABLE IF NOT EXISTS daily_sales
(
    day              Date,
    orders           SimpleAggregateFunction(sum, UInt64),
    cancellations    SimpleAggregateFunction(sum, UInt64),
    gross_revenue    SimpleAggregateFunction(sum, Decimal(38, 2)),
    unique_customers AggregateFunction(uniq, String)
)
ENGINE = AggregatingMergeTree
ORDER BY day;

CREATE MATERIALIZED VIEW IF NOT EXISTS daily_sales_mv TO daily_sales AS
SELECT
    toDate(occurred_at)                                   AS day,
    countIf(event_type = 'OrderCreated')                  AS orders,
    countIf(event_type = 'OrderCancelled')                AS cancellations,
    sumIf(total_amount, event_type = 'OrderCreated')      AS gross_revenue,
    uniqStateIf(customer_id, event_type = 'OrderCreated') AS unique_customers
FROM order_events
GROUP BY day;
