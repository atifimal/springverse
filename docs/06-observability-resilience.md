# Observability and resilience: Prometheus, Grafana, OpenTelemetry, Resilience4j

**Everywhere:** every service and the gateway. Shared settings in [`config-repo/application.yml`](../config-repo/application.yml),
infrastructure in [`infra/`](../infra) (`prometheus/`, `grafana/`, Jaeger in `docker-compose.yml`).

## The picture

```
                    metrics (pull, every 10 s)                          traces (push, OTLP/HTTP :4318)
   ┌────────────┐  GET /actuator/prometheus  ┌────────────┐      ┌──────────────────────────────────┐
   │ Prometheus │──────────────────────────► │ gateway    │ ───► │ Jaeger :16686                    │
   │ :9090      │                            │ services   │      │  one trace per request:          │
   └─────┬──────┘                            └────────────┘      │  gateway → order-service →       │
         │ PromQL                                                │  outbox publish → Kafka →        │
   ┌─────▼──────┐   exemplar (trace_id) link                     │  audit + notification consumers  │
   │ Grafana    │───────────────────────────────────────────────►└──────────────────────────────────┘
   │ :3000      │
   └────────────┘
```

Metrics answer "how much, how fast, how often" for the whole system. Traces answer "what happened to *this*
request". Exemplars connect the two: a dot on the latency chart is a real request, one click opens its trace.

## 1. Metrics: Micrometer → Prometheus

Every service has `micrometer-registry-prometheus` and exposes `/actuator/prometheus`. Prometheus pulls from it
every 10 s ([`prometheus.yml`](../infra/prometheus/prometheus.yml)). The gateway and order-service let the
endpoint through without a token. In production, actuator would get its own port (`management.server.port`)
that only the monitoring network can reach.

Set once in `config-repo/application.yml`, so every service gets it:
- `management.metrics.tags.application`: an `application` label on every metric, which the dashboard groups by;
- `percentiles-histogram` for `http.server.requests`: histogram buckets, so Prometheus computes percentiles across
  instances (`histogram_quantile`) and can attach exemplars. With tracing on, Micrometer adds the current trace id
  to the buckets (`# {trace_id="..."}` in the OpenMetrics output).

| Metric (Prometheus name) | Comes from | Tells you |
|---|---|---|
| `http_server_requests_seconds_*` | Spring MVC / WebFlux, automatic | traffic, latency, errors per endpoint |
| `orders_create_seconds_*`, `orders_cancel_seconds_*` | `@Observed` on [`OrderService`](../services/order-service/src/main/java/com/springverse/order/order/OrderService.java) | business throughput and duration |
| `outbox_pending` | [`OutboxMetrics`](../services/order-service/src/main/java/com/springverse/order/outbox/OutboxMetrics.java) (a gauge) | events not yet in Kafka; should stay near 0 |
| `cache_two_level_gets_total{result}` | [`CacheStatistics`](../services/product-service/src/main/java/com/springverse/product/cache/CacheStatistics.java) | L1 / L2 hits, misses, skipped L2 calls |
| `resilience4j_circuitbreaker_state{name,state}` | resilience4j-micrometer | which breakers are open |
| `kafka_consumer_fetch_manager_records_lag_max` | Kafka client metrics, bound by Spring Kafka | how far behind a consumer is |
| `jvm_*`, `process_*`, `hikaricp_*` | automatic | memory, threads, connection pools |

**Grafana** starts with both data sources and the
[`springverse overview`](../infra/grafana/dashboards/springverse-overview.json) dashboard already provisioned
(`infra/grafana/provisioning`): request rate, p95 latency with exemplars, 5xx and 429 rates, open circuit
breakers, outbox backlog, consumer lag, cache hit mix, orders per second, heap.

The OpenTelemetry starter could also push metrics over OTLP. That is switched off in each service
(`management.otlp.metrics.export.enabled: false`), so metrics have one path.

## 2. Resilience4j

A **circuit breaker** watches the outcome of calls to a dependency. While most calls succeed it is *closed*.
When the failure rate (or the share of slow calls) in a sliding window crosses a threshold, it *opens*: calls
fail immediately with `CallNotPermittedException`, without touching the dependency. After a wait it goes
*half-open*, lets a few trial calls through, and closes again if they work. Two things are gained: callers stop
waiting for timeouts, and a struggling dependency gets room to recover.

Three breakers, wired three different ways:

| Where | Name | How it is wired | When open |
|---|---|---|---|
| api-gateway, each route | `order-service`, `product-service`, ... | `CircuitBreaker` filter in the route ([`application.yml`](../platform/api-gateway/src/main/resources/application.yml)), Spring Cloud CircuitBreaker on reactive Resilience4j, plus a 5 s time limit | [`FallbackController`](../platform/api-gateway/src/main/java/com/springverse/gateway/FallbackController.java): 503 with `Retry-After`; 504 on timeout; 503 when the service is unreachable |
| product-service | `redis` | Resilience4j API in code: [`RedisCircuitBreakerConfig`](../services/product-service/src/main/java/com/springverse/product/resilience/RedisCircuitBreakerConfig.java), used by `TwoLevelCache` and `RateLimitInterceptor` | L2 cache skipped, rate limiter lets the request through, without waiting for Redis' 500 ms timeout |
| notification-service | `notification-channel` | annotation: `@CircuitBreaker` on [`NotificationSender.send`](../services/notification-service/src/main/java/com/springverse/notification/sender/NotificationSender.java) (`resilience4j-spring-boot4` + AspectJ) | the send fails fast; the record moves on through the retry topics, nothing is lost |

Details worth noticing:
- **All configuration is in `resilience4j.*` properties**: `configs.default` for shared settings (the gateway),
  `instances.<name>` for one breaker. The gateway test sets `configs.default` and checks the gateway honours it.
- **Not every exception is a failure.** `ignore-exceptions` keeps a `RecipientRejectedException` (one bad address)
  or a Redis `SerializationException` (a bug) from opening a breaker. They say nothing about the dependency's health.
- **Health**: product-service and notification-service show breaker states under `/actuator/health`, with
  `allow-health-indicator-to-fail: false`. An open Redis breaker must not mark product-service DOWN, because the
  service still works without Redis.
- **State** at `/actuator/circuitbreakers` (product, notification; behind a token at the gateway) and in Prometheus.
- **No extra retries.** The Kafka consumers already retry (retry topics, blocking back-off). Retries at the gateway
  would multiply the load on a struggling service; if added, only for idempotent `GET`s.

## 3. Tracing: OpenTelemetry

Spring Boot 4's `spring-boot-starter-opentelemetry` brings the OpenTelemetry SDK, the Micrometer Tracing bridge and
the OTLP exporter. Code is instrumented through Micrometer's **Observation** API: one observation produces both a
timer and a span. Traces go to Jaeger (`management.opentelemetry.tracing.export.otlp.endpoint`, set in config-repo).

What ends up in one trace, without tracing code in the services:
- the gateway's server span and its call to the service: the W3C `traceparent` header is added to the request;
- the service's server span (Spring MVC), and `@Observed` methods inside it (`create order`);
- Kafka: `spring.kafka.template.observation-enabled` and `spring.kafka.listener.observation-enabled` put
  `traceparent` into the record headers and continue the trace in the consumers (audit, notification, including
  the retry topics).

**The outbox breaks the chain, so it is carried across by hand.** The relay publishes on a scheduler thread, long
after the request has finished, so its Kafka send would start a fresh trace.
[`OutboxTracing`](../services/order-service/src/main/java/com/springverse/order/outbox/OutboxTracing.java) stores
the request's `traceparent` in the outbox row (`trace_parent` column, migration V3), and the relay sends inside an
`outbox publish` span that continues it. In Jaeger the gap between the request and `outbox publish` is the outbox
delay.

Notes:
- **Log correlation**: log lines carry `[application] [thread] [traceId-spanId]`, so a trace id from Jaeger finds
  the matching log lines.
- **Sampling** is 100 % (`management.tracing.sampling.probability: 1.0`), right for local use. Production systems
  usually sample a few percent. Spans of `@Scheduled` methods are switched off
  (`management.observations.enable.tasks.scheduled.execution: false`): the relay polls twice a second and would
  flood Jaeger with empty traces.
- **analytics-service is not part of the traces.** Its listener receives up to 1000 records from many different
  traces in one call, and a span has a single parent. OpenTelemetry models that with span links, which Spring
  Kafka's observation does not create for batch listeners.
- Database calls are not traced. `datasource-micrometer` would add a span per JDBC statement.
- Without Jaeger the exporter logs `Failed to export spans` every few seconds and drops them. The services are
  not affected.

## 4. Testcontainers across the services

| Module | Containers | Tests |
|---|---|---|
| order-service | 2 × PostgreSQL (one per datasource) | `MultiDataSourceIntegrationTest`, `OrderEventsIntegrationTest` |
| notification-service | PostgreSQL | `OrderEventsListenerIntegrationTest` |
| product-service | PostgreSQL, Redis | `ProductCachingIntegrationTest`, `RateLimitIntegrationTest` |
| analytics-service | ClickHouse | `ClickHouseIntegrationTest` |
| api-gateway | Redis | `GatewayRateLimitIntegrationTest` (the 429 from the gateway's limiter) |

Kafka always runs in-process (`@EmbeddedKafka`). Containers are *singletons*: started once per JVM and shared by
all test classes of a module, so Spring can reuse one application context. `@Testcontainers(disabledWithoutDocker = true)`
skips these tests on a machine without Docker instead of failing the build. Everything else (gateway routing,
security and resilience, the circuit breakers, `OutboxTracing`, the cache logic) runs without Docker.

| New test | Covers |
|---|---|
| [`GatewayResilienceTest`](../platform/api-gateway/src/test/java/com/springverse/gateway/GatewayResilienceTest.java) | 504 for a slow service, 503 for an unreachable one, the breaker opening (`Retry-After`) |
| [`GatewayRateLimitIntegrationTest`](../platform/api-gateway/src/test/java/com/springverse/gateway/GatewayRateLimitIntegrationTest.java) | 429 over the budget, separate buckets per user (Docker) |
| [`TwoLevelCacheTest`](../services/product-service/src/test/java/com/springverse/product/cache/TwoLevelCacheTest.java) | after repeated Redis failures, Redis is no longer called and L1 keeps working |
| [`NotificationSenderCircuitBreakerTest`](../services/notification-service/src/test/java/com/springverse/notification/sender/NotificationSenderCircuitBreakerTest.java) | `@CircuitBreaker` opens on channel failures, ignores rejected recipients |
| [`OutboxTracingTest`](../services/order-service/src/test/java/com/springverse/order/outbox/OutboxTracingTest.java) | the relay's span has the request's trace id and the request's span as parent |

## Try it

```bash
docker compose -f infra/docker-compose.yml up -d
./mvnw install -DskipTests
# config-server first (it serves the tracing and metrics settings), then discovery-server, api-gateway, services

TOKEN=$(curl -s -d client_id=springverse-cli -d grant_type=password -d username=alice -d password=alice \
  http://localhost:8180/realms/springverse/protocol/openid-connect/token | jq -r .access_token)
for i in $(seq 1 50); do
  curl -s -X POST localhost:8080/api/orders -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
    -d '{"items":[{"productId":"KB-001","quantity":1,"unitPrice":89.90}]}' > /dev/null
  curl -s localhost:8080/api/products/1 > /dev/null
done
```

- **Grafana** http://localhost:3000 → Dashboards → springverse → *springverse overview*.
- **Jaeger** http://localhost:16686 → service `order-service` → Find Traces, open one of the `POST` traces: the
  gateway, order-service, `create order`, `outbox publish`, the Kafka send and both consumers in one trace.
- **Prometheus** http://localhost:9090 → Status → Targets shows the scraped services; try
  `histogram_quantile(0.95, sum by (le, application) (rate(http_server_requests_seconds_bucket[5m])))`.
- **Break things:**
  - `docker compose -f infra/docker-compose.yml stop redis`, then request products: after a few slow calls the
    `redis` breaker opens (dashboard, `/actuator/circuitbreakers` on :8082) and responses are fast again.
  - Stop notification-service and call `GET /api/notifications` through the gateway: 503, then 503 with
    `Retry-After` once the gateway's breaker is open.
