package com.springverse.product.lock;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * A Redisson client next to Spring Data Redis, pointed at the same server ({@code spring.data.redis.*}).
 * Spring Data Redis covers caching, templates and pub/sub. Redisson adds ready-made distributed objects:
 * locks, semaphores, rate limiters, queues.
 */
@Configuration(proxyBeanMethods = false)
public class RedissonConfig {

    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient(@Value("${spring.data.redis.host:localhost}") String host,
                                         @Value("${spring.data.redis.port:6379}") int port) {
        Config config = new Config();
        config.useSingleServer()
                .setAddress("redis://%s:%d".formatted(host, port))
                .setConnectionMinimumIdleSize(2)
                .setConnectionPoolSize(8);
        return Redisson.create(config);
    }
}
