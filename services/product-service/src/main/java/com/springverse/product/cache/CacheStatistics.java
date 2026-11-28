package com.springverse.product.cache;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Counts where each cache read was answered. Visible at
 * {@code /actuator/metrics/cache.two_level.gets?tag=result:l1_hit} (or {@code l2_hit}, {@code miss}).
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

    /** Current count for a cache and result ({@code l1_hit}, {@code l2_hit}, {@code miss}). */
    public double count(String cache, String result) {
        var counter = registry.find(METRIC).tags("cache", cache, "result", result).counter();
        return counter != null ? counter.count() : 0;
    }

    private void increment(String cache, String result) {
        registry.counter(METRIC, "cache", cache, "result", result).increment();
    }
}
