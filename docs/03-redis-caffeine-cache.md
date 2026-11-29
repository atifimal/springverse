# Redis + Caffeine: two-level cache, distributed lock, rate limiting

**Service:** `product-service` (port 8082) · **Code:** [`cache/`](../services/product-service/src/main/java/com/springverse/product/cache),
[`lock/`](../services/product-service/src/main/java/com/springverse/product/lock),
[`ratelimit/`](../services/product-service/src/main/java/com/springverse/product/ratelimit)

## 1. Two-level cache

```
            instance A                               instance B
   ┌───────────────────────────┐            ┌───────────────────────────┐
   │ @Cacheable                │            │                           │
   │   L1 Caffeine (30 s)  ◄───┼── miss ─┐  │   L1 Caffeine (30 s)      │
   └───────────────────────────┘         │  └─────────────▲─────────────┘
                                         ▼                │ drop L1 entry
                        L2 Redis  springverse:products::42 (10 min)
                                         │                │
                                     miss ▼                │
                                     PostgreSQL     pub/sub "springverse:cache-invalidation"
```

| | L1: Caffeine | L2: Redis |
|---|---|---|
| Where | inside each JVM | one server shared by all instances |
| Speed | nanoseconds, no serialization | about a millisecond, JSON over the network |
| Size / TTL | small, short (`products`: 30 s) | large, longer (`products`: 10 min) |
| After a restart | empty | still warm |

[`TwoLevelCache`](../services/product-service/src/main/java/com/springverse/product/cache/TwoLevelCache.java)
implements Spring's `Cache` interface, so the service code only uses the standard annotations
([`ProductService`](../services/product-service/src/main/java/com/springverse/product/product/ProductService.java)):

| Annotation | Used on | Effect |
|---|---|---|
| `@Cacheable(sync = true)` | `get`, `findByCategory` | cached value if present; on a miss only one thread per key loads |
| `@CachePut` | `update`, `decreaseStock` | runs the method and stores the new value, so the next read needs no query |
| `@CacheEvict` | `create`, `delete` | removes an entry, or a whole cache with `allEntries = true` |

### Details worth noticing

- **Keeping L1 consistent across instances.** On every write or evict the instance publishes a message on a
  Redis pub/sub channel. The other instances drop their L1 copy
  ([`CacheInvalidationListener`](../services/product-service/src/main/java/com/springverse/product/cache/CacheInvalidationListener.java)),
  and their next read goes to L2. Pub/sub does not retry, so a missed message leaves a stale L1 entry until the
  short L1 TTL expires. That TTL is the staleness bound.
- **Order of writes.** L2 is written before L1. The other way round, a concurrent reader could miss L1, read
  the old value from L2 and put it back into L1.
- **Cache after commit.** `@EnableCaching(order = HIGHEST_PRECEDENCE)` puts the cache advice outside the
  transaction advice, so `@CachePut` only runs after the commit. Otherwise a rolled-back update could be
  cached.
- **Typed JSON in Redis.** Each cache has a `JacksonJsonRedisSerializer` for its own value type
  (`ProductResponse`, `List<ProductResponse>`). The popular alternative writes Java class names into the JSON
  ("default typing"), which is a known deserialization risk.
- **Caching DTOs, not entities.** `ProductResponse` is cached, so the cache format does not change with the
  persistence model.
- **Redis down.** L2 errors are caught inside `TwoLevelCache`: a failed read counts as a miss, a failed write
  is skipped. The service keeps answering from L1 and the database. This has to be handled inside the cache:
  in the `sync = true` path, an exception reaches Spring as a failure of the cached method, and
  `CacheErrorHandler` never sees it. Found by stopping Redis during a test.
- **Circuit breaker in front of Redis.** Each failed call would still cost the Redis command timeout (500 ms).
  All L2 calls (and the rate limiter's) go through the Resilience4j breaker `redis`
  ([`RedisCircuitBreakerConfig`](../services/product-service/src/main/java/com/springverse/product/resilience/RedisCircuitBreakerConfig.java)):
  after repeated failures it opens and Redis is skipped at once for 10 s. See
  [06 – Observability and resilience](06-observability-resilience.md#2-resilience4j).
- **Metrics.** `/actuator/metrics/cache.two_level.gets?tag=result:l1_hit` (also `l2_hit`, `miss`, and
  `l2_skipped` while the breaker is open).

## 2. Distributed lock (Redisson)

[`StockService.reserve`](../services/product-service/src/main/java/com/springverse/product/product/StockService.java)
reads the stock, checks it and writes it back. Two requests running at the same time, even on different
instances, could both see "5 left". [`DistributedLock`](../services/product-service/src/main/java/com/springverse/product/lock/DistributedLock.java)
wraps that sequence in a Redisson `RLock` named after the product.

- **Wait time** (3 s): after that the caller gets HTTP 409 (`LockUnavailableException`).
- **Watchdog**: no fixed lease. Redisson keeps extending the lock while the JVM is alive, and it expires if
  the instance dies.
- **Lock outside the transaction**: it is released after the commit, so the next holder reads the new stock.
- **Limits**: with a single Redis node, a failover can lose a lock. Protect the data as well (here the
  `@Version` column).
- For a single-row change the database could do it alone (`UPDATE ... SET stock = stock - ? WHERE stock >= ?`).
  The lock is the tool when the critical section spans several rows or systems.

Test: 10 parallel buyers, 5 in stock → exactly 5 succeed, stock ends at 0.

## 3. Rate limiting (Redis + Lua)

[`RedisRateLimiter`](../services/product-service/src/main/java/com/springverse/product/ratelimit/RedisRateLimiter.java)
counts requests per client (`X-Client-Id` header, or the IP address) in a fixed window. A Lua script runs
`INCR` + `PEXPIRE` + `PTTL` atomically in Redis. As separate calls, a crash between them could leave a counter
without expiry and block the client for good.

- Responses carry `X-RateLimit-Limit` and `X-RateLimit-Remaining`; over the limit: `429` with `Retry-After`.
- **Fail open**: if Redis is down, requests are let through (without waiting, once the `redis` circuit
  breaker is open).
- Fixed windows allow up to 2× the limit around a window boundary. Sliding windows or token buckets
  (Redisson `RRateLimiter`, Bucket4j) avoid that. In phase 6 rate limiting moves to the gateway.
- Settings: `app.rate-limit.requests` (50) per `app.rate-limit.window` (10 s).

## 4. Spring Data JDBC

Products are stored with Spring Data JDBC: an immutable `record` as the aggregate, derived queries,
optimistic locking with `@Version`. No persistence context, lazy loading or dirty checking: `save()` writes
exactly what it is given. The project now shows three ways to reach PostgreSQL: JPA (order-service),
`JdbcClient` (notification-service) and Spring Data JDBC (product-service).

## 5. Tests

- [`TwoLevelCacheTest`](../services/product-service/src/test/java/com/springverse/product/cache/TwoLevelCacheTest.java):
  the cache logic with no Redis or Docker (Caffeine + an in-memory map). Includes the "Redis down" case.
- [`ProductCachingIntegrationTest`](../services/product-service/src/test/java/com/springverse/product/ProductCachingIntegrationTest.java):
  L1 hit, value in Redis, invalidation from another instance followed by an L2 hit, `@CachePut`, category
  eviction, overselling prevented by the lock.
- [`RateLimitIntegrationTest`](../services/product-service/src/test/java/com/springverse/product/RateLimitIntegrationTest.java):
  4th request in the window gets 429, a different client is unaffected.

## Try it

```bash
docker compose -f infra/docker-compose.yml up -d
./mvnw install -DskipTests
./mvnw -pl services/product-service spring-boot:run

curl localhost:8082/api/products/1          # miss: "Cache miss" in the log
curl localhost:8082/api/products/1          # L1 hit: no log line
curl "localhost:8082/actuator/metrics/cache.two_level.gets?tag=result:l1_hit"
curl -X POST localhost:8082/api/products/4/reserve -H 'Content-Type: application/json' -d '{"quantity":1}'
for i in $(seq 1 60); do curl -s -o /dev/null -w "%{http_code} " localhost:8082/api/products/1; done   # 429s after 50
```

Run a second instance with `--server.port=8092` to watch the pub/sub invalidation between instances.
RedisInsight (http://localhost:5540) shows the `springverse:*` keys.
