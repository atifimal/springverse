package com.springverse.product.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

/** Broadcasts cache changes to the other instances over a Redis pub/sub channel. */
public class CacheInvalidationPublisher {

    public static final String CHANNEL = "springverse:cache-invalidation";

    private static final Logger log = LoggerFactory.getLogger(CacheInvalidationPublisher.class);

    private final StringRedisTemplate redis;
    private final JsonMapper jsonMapper;
    private final String instanceId = UUID.randomUUID().toString();

    public CacheInvalidationPublisher(StringRedisTemplate redis, JsonMapper jsonMapper) {
        this.redis = redis;
        this.jsonMapper = jsonMapper;
    }

    public void evicted(String cacheName, String key) {
        publish(new CacheInvalidation(instanceId, cacheName, key));
    }

    public void cleared(String cacheName) {
        publish(new CacheInvalidation(instanceId, cacheName, null));
    }

    public String instanceId() {
        return instanceId;
    }

    private void publish(CacheInvalidation message) {
        try {
            redis.convertAndSend(CHANNEL, jsonMapper.writeValueAsString(message));
        } catch (RuntimeException e) {
            // The local change is already done; other instances fall back on their short L1 TTL.
            log.warn("Could not publish cache invalidation {}: {}", message, e.getMessage());
        }
    }
}
