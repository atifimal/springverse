package com.springverse.product.cache;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Counts where each cache read was answered. Visible at
 * {@code /actuator/metrics/cache.two_level.gets?tag=result:l1_hit} (or {@code l2_hit}, {@code miss}), and in
 * Prometheus as {@code cache_two_level_gets_total}. {@code l2_skipped} counts L2 calls that were skipped
 * because the Redis circuit breaker was open.
 */
public class CacheStatistics {

    private static final String METRIC = "cache.two_level.gets";

    private final MeterRegistry registry;

    public CacheStatistics(MeterRegistry registry) {
        this.registry = registry;
    }

    void l1Hit(String cache) {
        increment(cache, "l1_hit");
    }

    void l2Hit(String cache) {
        increment(cache, "l2_hit");
    }

    void miss(String cache) {
        increment(cache, "miss");
    }

    void l2Skipped(String cache) {
        increment(cache, "l2_skipped");
    }

    /** Current count for a cache and result ({@code l1_hit}, {@code l2_hit}, {@code miss}). */
    public double count(String cache, String result) {
        var counter = registry.find(METRIC).tags("cache", cache, "result", result).counter();
        return counter != null ? counter.count() : 0;
    }

    private void increment(String cache, String result) {
        registry.counter(METRIC, "cache", cache, "result", result).increment();
    }
}
