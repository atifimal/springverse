package com.springverse.product.cache;

import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.concurrent.ConcurrentMapCache;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** The two-level logic on its own: Caffeine as L1, an in-memory map standing in for Redis as L2. */
class TwoLevelCacheTest {

    private CaffeineCache local;
    private ConcurrentMapCache remote;
    private RecordingPublisher published;
    private CacheStatistics statistics;
    private TwoLevelCache cache;

    @BeforeEach
    void setUp() {
        local = new CaffeineCache("products", Caffeine.newBuilder().build(), false);
        remote = new ConcurrentMapCache("products", false);
        published = new RecordingPublisher();
        statistics = new CacheStatistics(new SimpleMeterRegistry());
        cache = new TwoLevelCache("products", local, remote, published, statistics, CircuitBreaker.ofDefaults("redis"));
    }

    @Test
    void aMissLoadsOnceAndFillsBothLevels() {
        AtomicInteger loads = new AtomicInteger();

        assertThat(cache.get(1L, () -> "keyboard-" + loads.incrementAndGet())).isEqualTo("keyboard-1");
        assertThat(cache.get(1L, () -> "keyboard-" + loads.incrementAndGet())).isEqualTo("keyboard-1");

        assertThat(loads).hasValue(1);
        assertThat(local.get("1")).isNotNull();
        assertThat(remote.get("1")).isNotNull();
        assertThat(statistics.count("products", "miss")).isEqualTo(1);
        assertThat(statistics.count("products", "l1_hit")).isEqualTo(1);
    }

    @Test
    void anL2HitIsCopiedIntoL1() {
        remote.put("1", "from-redis");

        assertThat(cache.get(1L).get()).isEqualTo("from-redis");

        assertThat(local.get("1").get()).isEqualTo("from-redis");
        assertThat(statistics.count("products", "l2_hit")).isEqualTo(1);
    }

    @Test
    void putAndEvictUpdateBothLevelsAndNotifyOtherInstances() {
        cache.put(1L, "v1");
        assertThat(local.get("1").get()).isEqualTo("v1");
        assertThat(remote.get("1").get()).isEqualTo("v1");

        cache.evict(1L);
        assertThat(local.get("1")).isNull();
        assertThat(remote.get("1")).isNull();

        assertThat(published.messages).containsExactly("evict products 1", "evict products 1");
    }

    @Test
    void aRemoteInvalidationDropsOnlyTheLocalCopy() {
        cache.put(1L, "v1");

        cache.evictLocal("1");

        assertThat(cache.isCachedLocally(1L)).isFalse();
        assertThat(remote.get("1")).isNotNull(); // still there for the next read
    }

    @Test
    void clearEmptiesBothLevels() {
        cache.put(1L, "a");
        cache.put(2L, "b");

        cache.clear();

        assertThat(local.get("1")).isNull();
        assertThat(remote.get("2")).isNull();
        assertThat(published.messages).last().isEqualTo("clear products");
    }

    @Test
    void whenRedisIsDownReadsFallBackToTheLoaderAndWritesStillUpdateL1() {
        var brokenRemote = new ConcurrentMapCache("products", false) {
            @Override
            public ValueWrapper get(Object key) {
                throw new IllegalStateException("Redis command timed out");
            }

            @Override
            public void put(Object key, Object value) {
                throw new IllegalStateException("Redis command timed out");
            }
        };
        cache = new TwoLevelCache("products", local, brokenRemote, published, statistics, CircuitBreaker.ofDefaults("redis"));

        // The sync path (@Cacheable(sync = true)) must not turn a Redis error into a failed request.
        assertThat(cache.get(1L, () -> "from-database")).isEqualTo("from-database");
        assertThat(cache.isCachedLocally(1L)).isTrue();

        cache.put(2L, "updated");
        assertThat(cache.get(2L).get()).isEqualTo("updated");
    }

    @Test
    void afterRepeatedRedisFailuresTheCircuitBreakerOpensAndRedisIsNoLongerCalled() {
        AtomicInteger redisCalls = new AtomicInteger();
        var brokenRemote = new ConcurrentMapCache("products", false) {
            @Override
            public ValueWrapper get(Object key) {
                redisCalls.incrementAndGet();
                throw new IllegalStateException("Redis command timed out");
            }

            @Override
            public void put(Object key, Object value) {
                redisCalls.incrementAndGet();
                throw new IllegalStateException("Redis command timed out");
            }
        };
        // Opens when at least half of the last 4 calls failed.
        CircuitBreaker breaker = CircuitBreaker.of("redis", CircuitBreakerConfig.custom()
                .slidingWindowSize(4)
                .minimumNumberOfCalls(4)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofMinutes(1))
                .build());
        cache = new TwoLevelCache("products", local, brokenRemote, published, statistics, breaker);

        cache.get(1L, () -> "a"); // L2 get + L2 put fail
        cache.get(2L, () -> "b"); // two more failures: the breaker opens
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(redisCalls).hasValue(4);

        // From now on Redis is skipped without a call (and without waiting for its timeout).
        assertThat(cache.get(3L, () -> "c")).isEqualTo("c");
        assertThat(redisCalls).hasValue(4);
        assertThat(statistics.count("products", "l2_skipped")).isEqualTo(2);
        // L1 keeps working.
        assertThat(cache.get(1L, () -> "not called")).isEqualTo("a");
    }

    /** Records what would have been published to Redis. */
    static class RecordingPublisher extends CacheInvalidationPublisher {

        final List<String> messages = new ArrayList<>();

        RecordingPublisher() {
            super(null, null);
        }

        @Override
        public void evicted(String cacheName, String key) {
            messages.add("evict " + cacheName + " " + key);
        }

        @Override
        public void cleared(String cacheName) {
            messages.add("clear " + cacheName);
        }
    }
}
