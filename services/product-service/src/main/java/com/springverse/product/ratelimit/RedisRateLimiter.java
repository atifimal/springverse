package com.springverse.product.ratelimit;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Fixed-window rate limiting with a Lua script.
 *
 * <p>The script runs atomically inside Redis: increment the client's counter, start the window's expiry on the
 * first request, return the count and the time left. Done as separate {@code INCR} and {@code PEXPIRE} calls
 * from Java, a crash between them would leave a counter that never expires, and the client would be blocked
 * for good.
 *
 * <p>Fixed windows allow a burst of up to twice the limit around a window boundary. Sliding windows or token
 * buckets avoid that; Redisson's {@code RRateLimiter} or Bucket4j provide them ready-made.
 */
@Component
public class RedisRateLimiter {

    private static final String KEY_PREFIX = "springverse:rate:";

    private static final RedisScript<List> SCRIPT = RedisScript.of("""
            local current = redis.call('INCR', KEYS[1])
            if current == 1 then
              redis.call('PEXPIRE', KEYS[1], ARGV[1])
            end
            return {current, redis.call('PTTL', KEYS[1])}
            """, List.class);

    private final StringRedisTemplate redis;
    private final RateLimitProperties properties;

    public RedisRateLimiter(StringRedisTemplate redis, RateLimitProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    public Decision tryAcquire(String clientId) {
        List<?> result = redis.execute(SCRIPT, List.of(KEY_PREFIX + clientId),
                String.valueOf(properties.window().toMillis()));
        long count = ((Number) result.get(0)).longValue();
        long millisLeft = Math.max(((Number) result.get(1)).longValue(), 0);
        long remaining = Math.max(properties.requests() - count, 0);
        return new Decision(count <= properties.requests(), properties.requests(), remaining, millisLeft);
    }

    public record Decision(boolean allowed, int limit, long remaining, long millisUntilReset) {
    }
}
