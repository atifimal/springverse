package com.springverse.product.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * @param requests how many requests a client may make per window
 * @param window   length of the window
 */
@ConfigurationProperties("app.rate-limit")
public record RateLimitProperties(boolean enabled, int requests, Duration window) {
}
