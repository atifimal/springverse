package com.springverse.product.resilience;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * One Resilience4j circuit breaker for everything that talks to Redis through Lettuce: the L2 cache and the
 * rate limiter. Both already fail open, but each failed call still waits for the Redis command timeout
 * (500 ms). With Redis down, every request would pay that price, several times.
 *
 * <p>The breaker counts failures. Once half of the last 20 calls failed (or took longer than 200 ms), it
 * <b>opens</b>: for 10 s, calls are refused at once ({@code CallNotPermittedException}) and the callers skip
 * Redis without waiting. Then it lets 3 trial calls through (<b>half-open</b>) and closes again if they work.
 *
 * <p>The settings live in {@code application.yml} under {@code resilience4j.circuitbreaker.instances.redis}. The
 * registry comes from {@code resilience4j-spring-boot4}, which also publishes the state as metrics
 * ({@code resilience4j_circuitbreaker_state}) and at {@code /actuator/circuitbreakers}.
 *
 * <p>The Redisson lock is not behind this breaker: reserving stock needs the lock, so there is nothing to fall
 * back to and the request fails anyway.
 */
@Configuration(proxyBeanMethods = false)
public class RedisCircuitBreakerConfig {

    public static final String NAME = "redis";

    @Bean
    public CircuitBreaker redisCircuitBreaker(CircuitBreakerRegistry registry) {
        return registry.circuitBreaker(NAME);
    }
}
