package com.springverse.product.cache;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.springverse.product.product.ProductDtos.ProductResponse;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Wires the two-level cache.
 *
 * <p><b>{@code @EnableCaching(order = HIGHEST_PRECEDENCE)}</b>: the caching advice wraps the transaction advice
 * (which has the lowest precedence), so a method's transaction commits <i>before</i> {@code @CachePut} or
 * {@code @CacheEvict} touches the cache. With the default ordering the two are unordered, and the cache can be
 * updated with data that is then rolled back.
 *
 * <p><b>Typed Redis values</b>: each Redis cache gets a JSON serializer for its own value type. The common
 * alternative, one serializer that writes Java class names into the JSON ("default typing"), lets whoever can
 * write to Redis choose which classes get instantiated, a known deserialization risk.
 *
 * <p>Error handling lives in {@link CacheErrorHandlingConfig}.
 */
@Configuration(proxyBeanMethods = false)
@EnableCaching(order = Ordered.HIGHEST_PRECEDENCE)
public class CacheConfig {

    @Bean
    public CacheInvalidationPublisher cacheInvalidationPublisher(StringRedisTemplate redis, JsonMapper jsonMapper) {
        return new CacheInvalidationPublisher(redis, jsonMapper);
    }

    @Bean
    public CacheStatistics cacheStatistics(MeterRegistry registry) {
        return new CacheStatistics(registry);
    }

    @Bean
    public TwoLevelCacheManager cacheManager(CacheProperties properties,
                                             RedisConnectionFactory connectionFactory,
                                             JsonMapper jsonMapper,
                                             CacheInvalidationPublisher invalidations,
                                             CacheStatistics statistics,
                                             CircuitBreaker redisCircuitBreaker) {
        Map<String, JavaType> valueTypes = Map.of(
                CacheNames.PRODUCTS, jsonMapper.constructType(ProductResponse.class),
                CacheNames.PRODUCTS_BY_CATEGORY, jsonMapper.getTypeFactory().constructCollectionType(List.class, ProductResponse.class));

        return new TwoLevelCacheManager(
                localCacheManager(properties),
                remoteCacheManager(properties, connectionFactory, jsonMapper, valueTypes),
                invalidations,
                statistics,
                redisCircuitBreaker);
    }

    /** Receives invalidations published by other instances. */
    @Bean
    public RedisMessageListenerContainer cacheInvalidationListenerContainer(RedisConnectionFactory connectionFactory,
                                                                            TwoLevelCacheManager cacheManager,
                                                                            JsonMapper jsonMapper,
                                                                            CacheInvalidationPublisher invalidations) {
        var container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(
                new CacheInvalidationListener(cacheManager, jsonMapper, invalidations.instanceId()),
                new ChannelTopic(CacheInvalidationPublisher.CHANNEL));
        return container;
    }

    private static SimpleCacheManager localCacheManager(CacheProperties properties) {
        List<Cache> caches = properties.caches().entrySet().stream()
                .map(entry -> (Cache) new CaffeineCache(entry.getKey(), Caffeine.newBuilder()
                        .expireAfterWrite(entry.getValue().localTtl())
                        .maximumSize(entry.getValue().localMaxSize())
                        .build(), false))
                .toList();
        var manager = new SimpleCacheManager();
        manager.setCaches(caches);
        manager.afterPropertiesSet();
        return manager;
    }

    private static RedisCacheManager remoteCacheManager(CacheProperties properties,
                                                        RedisConnectionFactory connectionFactory,
                                                        JsonMapper jsonMapper,
                                                        Map<String, JavaType> valueTypes) {
        RedisCacheConfiguration defaults = RedisCacheConfiguration.defaultCacheConfig()
                .disableCachingNullValues()
                .prefixCacheNameWith("springverse:"); // keys look like springverse:products::42

        Map<String, RedisCacheConfiguration> configurations = new HashMap<>();
        properties.caches().forEach((name, spec) -> {
            JavaType valueType = valueTypes.get(name);
            if (valueType == null) {
                throw new IllegalStateException("No value type registered for cache '%s'".formatted(name));
            }
            configurations.put(name, defaults
                    .entryTtl(spec.remoteTtl())
                    .serializeValuesWith(SerializationPair.fromSerializer(new JacksonJsonRedisSerializer<>(jsonMapper, valueType))));
        });

        RedisCacheManager manager = RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(defaults)
                .withInitialCacheConfigurations(configurations)
                .disableCreateOnMissingCache()
                .build();
        manager.afterPropertiesSet();
        return manager;
    }
}
