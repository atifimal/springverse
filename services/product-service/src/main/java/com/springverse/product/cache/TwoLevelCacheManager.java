package com.springverse.product.cache;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pairs the cache of the same name from two cache managers (Caffeine and Redis) into a {@link TwoLevelCache}.
 * Only caches that both managers know are available; an unknown name returns {@code null}, which makes Spring
 * fail fast on a typo in a cache annotation.
 */
public class TwoLevelCacheManager implements CacheManager {

    private final CacheManager localManager;
    private final CacheManager remoteManager;
    private final CacheInvalidationPublisher invalidations;
    private final CacheStatistics statistics;
    private final CircuitBreaker redisCircuitBreaker;
    private final Map<String, TwoLevelCache> caches = new ConcurrentHashMap<>();

    public TwoLevelCacheManager(CacheManager localManager, CacheManager remoteManager,
                                CacheInvalidationPublisher invalidations, CacheStatistics statistics,
                                CircuitBreaker redisCircuitBreaker) {
        this.localManager = localManager;
        this.remoteManager = remoteManager;
        this.invalidations = invalidations;
        this.statistics = statistics;
        this.redisCircuitBreaker = redisCircuitBreaker;
    }

    @Override
    public TwoLevelCache getCache(String name) {
        return caches.computeIfAbsent(name, n -> {
            Cache local = localManager.getCache(n);
            Cache remote = remoteManager.getCache(n);
            if (local == null || remote == null) {
                return null;
            }
            return new TwoLevelCache(n, local, remote, invalidations, statistics, redisCircuitBreaker);
        });
    }

    @Override
    public Collection<String> getCacheNames() {
        return localManager.getCacheNames();
    }

    /** Applies an invalidation that came from another instance. */
    void onRemoteInvalidation(CacheInvalidation message) {
        TwoLevelCache cache = getCache(message.cacheName());
        if (cache == null) {
            return;
        }
        if (message.key() == null) {
            cache.clearLocal();
        } else {
            cache.evictLocal(message.key());
        }
    }
}
