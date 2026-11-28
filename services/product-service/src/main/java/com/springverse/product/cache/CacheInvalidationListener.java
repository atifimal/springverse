package com.springverse.product.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

/** Receives cache changes made by other instances and drops the matching L1 entries here. */
public class CacheInvalidationListener implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(CacheInvalidationListener.class);

    private final TwoLevelCacheManager cacheManager;
    private final JsonMapper jsonMapper;
    private final String instanceId;

    public CacheInvalidationListener(TwoLevelCacheManager cacheManager, JsonMapper jsonMapper, String instanceId) {
        this.cacheManager = cacheManager;
        this.jsonMapper = jsonMapper;
        this.instanceId = instanceId;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            var invalidation = jsonMapper.readValue(new String(message.getBody(), StandardCharsets.UTF_8), CacheInvalidation.class);
            if (instanceId.equals(invalidation.origin())) {
                return; // our own change, already applied
            }
            log.debug("Invalidating L1 entry from another instance: {}", invalidation);
            cacheManager.onRemoteInvalidation(invalidation);
        } catch (RuntimeException e) {
            log.warn("Ignoring malformed cache invalidation message: {}", e.getMessage());
        }
    }
}
