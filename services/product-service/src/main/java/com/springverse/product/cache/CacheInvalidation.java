package com.springverse.product.cache;

/**
 * Message sent over Redis pub/sub when an entry changes.
 *
 * @param origin    id of the instance that made the change; it ignores its own messages
 * @param cacheName the cache concerned
 * @param key       the key to drop, or {@code null} to drop the whole cache
 */
public record CacheInvalidation(String origin, String cacheName, String key) {
}
