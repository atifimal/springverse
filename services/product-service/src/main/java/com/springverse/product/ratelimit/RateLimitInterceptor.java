package com.springverse.product.ratelimit;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;

/**
 * Applies {@link RedisRateLimiter} to every API request. Clients are told where they stand through the usual
 * headers ({@code X-RateLimit-Limit}, {@code X-RateLimit-Remaining}, {@code Retry-After} on 429).
 *
 * <p>Clients are identified by the {@code X-Client-Id} header, falling back to the remote address. Behind the
 * api-gateway the header always holds the authenticated user (or the caller's IP); the gateway overwrites
 * whatever the client sent, so it cannot be spoofed there. Called directly, the header is only a hint.
 *
 * <p>If Redis is unavailable the request is let through ("fail open"): the limiter protects the service, and
 * it should not become the reason the service is down. The Redis circuit breaker (shared with the cache) keeps
 * an outage from adding the Redis timeout to every request.
 */
public class RateLimitInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(RateLimitInterceptor.class);

    private final RedisRateLimiter limiter;
    private final CircuitBreaker redisCircuitBreaker;

    public RateLimitInterceptor(RedisRateLimiter limiter, CircuitBreaker redisCircuitBreaker) {
        this.limiter = limiter;
        this.redisCircuitBreaker = redisCircuitBreaker;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        RedisRateLimiter.Decision decision;
        try {
            decision = redisCircuitBreaker.executeSupplier(() -> limiter.tryAcquire(clientId(request)));
        } catch (CallNotPermittedException e) {
            return true; // breaker open: Redis is known to be down, don't wait for it
        } catch (RuntimeException e) {
            log.warn("Rate limiter unavailable, letting the request through: {}", e.getMessage());
            return true;
        }

        response.setHeader("X-RateLimit-Limit", String.valueOf(decision.limit()));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(decision.remaining()));
        if (decision.allowed()) {
            return true;
        }

        long retryAfterSeconds = Math.max(1, (decision.millisUntilReset() + 999) / 1000);
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("""
                {"title":"Too many requests","status":429,"detail":"Rate limit of %d requests exceeded, retry in %d s"}"""
                .formatted(decision.limit(), retryAfterSeconds));
        return false;
    }

    private static String clientId(HttpServletRequest request) {
        String header = request.getHeader("X-Client-Id");
        return header != null && !header.isBlank() ? header : request.getRemoteAddr();
    }
}
