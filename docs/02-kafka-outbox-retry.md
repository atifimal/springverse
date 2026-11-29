# Kafka: Transactional Outbox, retry topics, DLT, idempotent consumers

**Services:** `order-service` (producer + one consumer), `notification-service` (consumer)
**Contracts:** [`shared/event-contracts`](../shared/event-contracts/src/main/java/com/springverse/events/order)

## The flow

```
order-service                                                    Kafka: order-events (3 partitions, key = orderId)
┌──────────────────────────────────────────────┐
│ OrderService.create()      one transaction   │
│   ├─ INSERT orders                           │
│   └─ INSERT outbox_events  ──┐               │
│                              │ OutboxRelay   │
│                              └─ every 500 ms ┼──► order-events ──┬──► group "order-audit"         → audit_db
└──────────────────────────────────────────────┘                   │       (AuditEventListener, order-service)
                                                                   └──► group "notification-service" → notification_db
                                                                           retry-1000 → retry-2000 → retry-4000 → dlt
```

## 1. Event contracts

[`OrderEvent`](../shared/event-contracts/src/main/java/com/springverse/events/order/OrderEvent.java) is a
`sealed interface` with two records, `OrderCreated` and `OrderCancelled`. Jackson's `@JsonTypeInfo` writes a
`"type"` field into the JSON, so consumers deserialize straight to `OrderEvent` and get the right record back
without Java class names in Kafka headers. Because the interface is sealed, a `switch` over event types is
exhaustive: a new event type breaks the build at every consumer until it is handled.

All events of an order use the order id as the **record key**, so they land in the same partition and are
consumed in order.

## 2. Transactional Outbox (order-service)

**Problem:** saving an order and sending a Kafka message are two separate systems. Whichever happens first,
a crash in between leaves them disagreeing: an event for an order that was rolled back, or an order whose
event was never sent.

**Solution:** [`OrderService`](../services/order-service/src/main/java/com/springverse/order/order/OrderService.java)
writes the event to an `outbox_events` table in the **same database transaction** as the order
([`OutboxWriter`](../services/order-service/src/main/java/com/springverse/order/outbox/OutboxWriter.java),
`Propagation.MANDATORY` makes sure there is one). A separate job,
[`OutboxRelay`](../services/order-service/src/main/java/com/springverse/order/outbox/OutboxRelay.java),
publishes unpublished rows and marks them published only after Kafka acknowledges them.

Details worth noticing:
- `SELECT ... FOR UPDATE SKIP LOCKED` lets several service instances run the relay without publishing the
  same rows.
- The batch is sent asynchronously and awaited once, rather than one blocking send per row.
- A partial index (`WHERE published_at IS NULL`) keeps the relay's query fast as published rows pile up.
- Producer settings: `acks=all` and `enable.idempotence=true`.
- Delivery is **at least once**: a crash after Kafka's ack but before the commit re-sends the batch. Hence
  idempotent consumers (below).
- The row also stores the request's trace context (`trace_parent`), so the relay's send joins the trace of
  the HTTP request that created the order
  ([`OutboxTracing`](../services/order-service/src/main/java/com/springverse/order/outbox/OutboxTracing.java),
  see [06](06-observability-resilience.md#3-tracing-opentelemetry)). `outbox_pending` in Prometheus shows the backlog.
- Not done here: deleting old published rows (a scheduled `DELETE`), and change data capture with Debezium
  as an alternative to polling.

## 3. Audit through Kafka (order-service)

Before this phase, `OrderService` wrote audit entries directly into the second database, in a separate
transaction that could commit even if the order did not. Now
[`AuditEventListener`](../services/order-service/src/main/java/com/springverse/order/audit/AuditEventListener.java)
consumes `order-events` in its own consumer group and writes the audit entry. An entry only exists for an
order change that was committed. It appears a moment later (eventual consistency).

**Idempotency:** `audit_log.event_id` is unique. A redelivered event fails the insert, and the listener
catches `DataIntegrityViolationException` and moves on.

## 4. Retry topics and DLT (notification-service)

[`OrderEventsListener`](../services/notification-service/src/main/java/com/springverse/notification/consumer/OrderEventsListener.java)
uses `@RetryableTopic`. A failing record is not retried in place, which would block its partition. It is
forwarded to a retry topic, consumed again after a back-off delay, and finally sent to the dead letter topic:

```
order-events → order-events-retry-1000 → order-events-retry-2000 → order-events-retry-4000 → order-events-dlt
```

- `exclude = RecipientRejectedException.class`: errors that retrying cannot fix go straight to the DLT.
- `NotificationSender` sits behind a circuit breaker (`@CircuitBreaker(name = "notification-channel")`). While
  the provider is down, sends fail at once and the records keep moving through the retry topics; see
  [06](06-observability-resilience.md#2-resilience4j).
- The `@DltHandler` stores a `FAILED` notification with the error from the `kafka_exception-message` header.
- Trade-off: a record on a retry topic can be overtaken by later events of the same order. Use blocking retries
  (`DefaultErrorHandler` + back-off) when strict ordering matters.
- Spring Kafka 4 has its own `@BackOff` annotation; Spring Retry's `@Backoff` is no longer used.

The fake [`NotificationSender`](../services/notification-service/src/main/java/com/springverse/notification/sender/NotificationSender.java)
fails on purpose depending on the customer id, so every path can be tried:

| customerId prefix | Result |
|-------------------|--------|
| `flaky-`   | fails twice, then succeeds through a retry topic → `SENT` |
| `down-`    | fails every time, retries run out → DLT → `FAILED` |
| `invalid-` | non-retryable, straight to the DLT → `FAILED` |
| anything else | `SENT` |

**Idempotency:** [`NotificationService.handle`](../services/notification-service/src/main/java/com/springverse/notification/notification/NotificationService.java)
inserts the row with `ON CONFLICT (event_id) DO NOTHING` *before* sending, inside one transaction. Already
handled → skip. Sending fails → rollback, and the retry starts clean.

## 5. Deserialization

Both consumers use `ErrorHandlingDeserializer` wrapping `JacksonJsonDeserializer` (Spring Kafka 4's Jackson 3
deserializer). A malformed message becomes an error for the error handler instead of an exception that is
thrown on every poll and blocks the partition.

## 6. Tests

Kafka tests run on an in-process broker (`@EmbeddedKafka` from spring-kafka-test), no Docker needed for
Kafka. PostgreSQL comes from Testcontainers.

- [`OrderEventsIntegrationTest`](../services/order-service/src/test/java/com/springverse/order/OrderEventsIntegrationTest.java):
  outbox row → Kafka record with `"type":"OrderCreated"`; a redelivered event is audited once.
- [`OrderEventsListenerIntegrationTest`](../services/notification-service/src/test/java/com/springverse/notification/OrderEventsListenerIntegrationTest.java):
  sent, duplicate, recovered by retry, straight to DLT, retries exhausted.

## Try it

> Since phase 6, order-service requires a Keycloak access token. Get one and call through the gateway as shown
> in [05 – Gateway and security](05-gateway-discovery-security.md#try-it), or add `-H "Authorization: Bearer $TOKEN"`
> to the order-service calls below.

```bash
docker compose -f infra/docker-compose.yml up -d
./mvnw install -DskipTests
./mvnw -pl services/order-service spring-boot:run          # :8081
./mvnw -pl services/notification-service spring-boot:run   # :8083

curl -X POST localhost:8081/api/orders -H 'Content-Type: application/json' \
  -d '{"customerId":"flaky-1","items":[{"productId":"p1","quantity":1,"unitPrice":10}]}'
curl "localhost:8083/api/notifications?customerId=flaky-1"
```

Kafka UI at http://localhost:8090 shows the topics, including the retry topics and the DLT, and the
messages in them.
