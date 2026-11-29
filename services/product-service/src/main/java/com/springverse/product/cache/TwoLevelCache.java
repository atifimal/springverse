package com.springverse.product.cache;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;

import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * A {@link Cache} made of two caches:
 * <pre>
 *   L1  local   Caffeine, in this JVM   nanoseconds, small, short TTL, one copy per instance
 *   L2  remote  Redis, shared           ~1 ms over the network, large, longer TTL, one copy for all instances
 * </pre>
 * <b>Read:</b> L1 → L2 (and copy into L1) → load from the database (and store in both).
 * <b>Write / evict:</b> L2 first, then L1, then tell the other instances to drop their L1 copy.
 *
 * <p>Other instances learn about changes through {@link CacheInvalidationPublisher} (Redis pub/sub). Pub/sub is
 * fire-and-forget, so a missed message leaves a stale L1 entry until its TTL runs out. The short L1 TTL is
 * what bounds that staleness.
 *
 * <p><b>Redis failures</b> never fail the caller: L2 is an optimisation, the database is the source of truth.
 * A failed L2 read counts as a miss, a failed L2 write is logged and skipped. Every L2 call goes through a
 * Resilience4j circuit breaker: after repeated failures it opens, and L2 is skipped without waiting for the
 * Redis command timeout ({@code spring.data.redis.timeout}) until Redis answers again. One gap remains: an
 * eviction that fails (or is skipped) while Redis is unreachable leaves the old value in L2 until its TTL ends.
 *
 * <p>Keys are turned into strings for both levels, as Redis does anyway. This way an invalidation message,
 * which carries the key as text, matches the L1 entry ({@code 42L} and {@code "42"} would otherwise differ).
 */
public class TwoLevelCache implements Cache {

    private static final Logger log = LoggerFactory.getLogger(TwoLevelCache.class);

    private final String name;
    private final Cache local;
    private final Cache remote;
    private final CacheInvalidationPublisher invalidations;
    private final CacheStatistics statistics;
    private final CircuitBreaker circuitBreaker;

    public TwoLevelCache(String name, Cache local, Cache remote, CacheInvalidationPublisher invalidations,
                         CacheStatistics statistics, CircuitBreaker circuitBreaker) {
        this.name = name;
        this.local = local;
        this.remote = remote;
        this.invalidations = invalidations;
        this.statistics = statistics;
        this.circuitBreaker = circuitBreaker;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public Object getNativeCache() {
        return this;
    }

    @Override
    public ValueWrapper get(Object key) {
        String k = keyOf(key);
        ValueWrapper value = local.get(k);
        if (value != null) {
            statistics.l1Hit(name);
            return value;
        }
        value = remoteGet(k);
        if (value != null) {
            statistics.l2Hit(name);
            local.put(k, value.get());
            return value;
        }
        statistics.miss(name);
        return null;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T get(Object key, Class<T> type) {
        ValueWrapper wrapper = get(key);
        Object value = wrapper != null ? wrapper.get() : null;
        if (value != null && type != null && !type.isInstance(value)) {
            throw new IllegalStateException("Cached value is not of required type [%s]: %s".formatted(type.getName(), value));
        }
        return (T) value;
    }

    /**
     * Used by {@code @Cacheable(sync = true)}. Caffeine runs the loader at most once per key at a time in this
     * JVM, so 100 concurrent requests for the same missing product cause one Redis lookup and at most one
     * database query per instance.
     *
     * <p>Redis errors must be handled in here: anything thrown inside the loader reaches Spring as "the cached
     * method failed", not as a cache error, so {@code CacheErrorHandler} would never see it.
     */
    @Override
    @SuppressWarnings("unchecked")
    public <T> T get(Object key, Callable<T> valueLoader) {
        String k = keyOf(key);
        ValueWrapper cached = local.get(k);
        if (cached != null) {
            statistics.l1Hit(name);
            return (T) cached.get();
        }
        return local.get(k, () -> {
            ValueWrapper fromRemote = remoteGet(k);
            if (fromRemote != null) {
                statistics.l2Hit(name);
                return (T) fromRemote.get();
            }
            statistics.miss(name);
            T loaded = valueLoader.call();
            remoteDo("put", k, () -> remote.put(k, loaded));
            return loaded;
        });
    }

    /*
     * Writes go to L2 before L1: if L1 were updated first, a concurrent reader could miss L1, find the old
     * value in L2 and copy it back into L1.
     */

    @Override
    public void put(Object key, Object value) {
        String k = keyOf(key);
        remoteDo("put", k, () -> remote.put(k, value));
        local.put(k, value);
        invalidations.evicted(name, k);
    }

    @Override
    public void evict(Object key) {
        String k = keyOf(key);
        remoteDo("evict", k, () -> remote.evict(k));
        local.evict(k);
        invalidations.evicted(name, k);
    }

    @Override
    public void clear() {
        remoteDo("clear", "*", remote::clear);
        local.clear();
        invalidations.cleared(name);
    }

    /** Called when another instance changed an entry: only the local copy is dropped. */
    void evictLocal(String key) {
        local.evict(key);
    }

    void clearLocal() {
        local.clear();
    }

    /** For tests and diagnostics: is the key in L1 right now? */
    public boolean isCachedLocally(Object key) {
        return local.get(keyOf(key)) != null;
    }

    private ValueWrapper remoteGet(String key) {
        return remoteCall("get", key, () -> remote.get(key));
    }

    private void remoteDo(String operation, String key, Runnable action) {
        remoteCall(operation, key, () -> {
            action.run();
            return null;
        });
    }

    private <R> R remoteCall(String operation, String key, Supplier<R> call) {
        try {
            return circuitBreaker.executeSupplier(call);
        } catch (CallNotPermittedException e) {
            // The breaker is open: Redis failed recently, so don't even try, and don't log every call.
            statistics.l2Skipped(name);
            return null;
        } catch (RuntimeException e) {
            log.warn("Redis {} failed for {}::{}, continuing without L2: {}", operation, name, key, e.getMessage());
            return null;
        }
    }

    private static String keyOf(Object key) {
        return String.valueOf(key);
    }
}
