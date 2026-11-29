package com.springverse.product.ratelimit;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registers the rate limiter for {@code /api/**}. Turn it off with {@code app.rate-limit.enabled=false}. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "app.rate-limit.enabled", matchIfMissing = true)
public class RateLimitConfig implements WebMvcConfigurer {

    private final RedisRateLimiter limiter;
    private final CircuitBreaker redisCircuitBreaker;

    public RateLimitConfig(RedisRateLimiter limiter, CircuitBreaker redisCircuitBreaker) {
        this.limiter = limiter;
        this.redisCircuitBreaker = redisCircuitBreaker;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RateLimitInterceptor(limiter, redisCircuitBreaker)).addPathPatterns("/api/**");
    }
}
