package com.springverse.product.ratelimit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registers the rate limiter for {@code /api/**}. Turn it off with {@code app.rate-limit.enabled=false}. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "app.rate-limit.enabled", matchIfMissing = true)
public class RateLimitConfig implements WebMvcConfigurer {

    private final RedisRateLimiter limiter;

    public RateLimitConfig(RedisRateLimiter limiter) {
        this.limiter = limiter;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RateLimitInterceptor(limiter)).addPathPatterns("/api/**");
    }
}
