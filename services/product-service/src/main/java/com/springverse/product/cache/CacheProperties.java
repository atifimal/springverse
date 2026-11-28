package com.springverse.product.cache;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Map;

/**
 * Per-cache settings from {@code app.cache.*}. The L1 TTL is short: it is the upper bound on how long an
 * instance can serve a stale value when an invalidation message is missed.
 */
@ConfigurationProperties("app.cache")
public record CacheProperties(Map<String, Spec> caches) {

    public record Spec(Duration localTtl, long localMaxSize, Duration remoteTtl) {
    }
}
