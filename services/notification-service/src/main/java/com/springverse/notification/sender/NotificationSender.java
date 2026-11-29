package com.springverse.notification.sender;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Stand-in for an e-mail or SMS provider. It only logs, but it can be made to fail on demand so the retry and
 * DLT paths can be watched. The customer id decides what happens:
 * <ul>
 *   <li>{@code flaky-*}: the first two attempts fail, the third one succeeds (recovered by a retry topic);</li>
 *   <li>{@code down-*}: every attempt fails (retries run out, the record ends up in the DLT);</li>
 *   <li>{@code invalid-*}: rejected, not retryable (straight to the DLT);</li>
 *   <li>anything else: sent.</li>
 * </ul>
 *
 * <p><b>Circuit breaker</b> ({@code notification-channel}, settings in {@code application.yml}). When the provider
 * keeps failing, the breaker opens and {@link #send} fails at once with {@code CallNotPermittedException}
 * instead of calling it. The record still follows the retry topics, so nothing is lost; the provider just gets
 * time to recover instead of a stream of requests. {@link RecipientRejectedException} is ignored by the
 * breaker: one bad address says nothing about the provider.
 *
 * <p>The annotation works through a Spring AOP proxy, so it applies to calls from other beans
 * ({@code NotificationService}), not to calls from inside this class.
 */
@Component
public class NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(NotificationSender.class);
    private static final int FLAKY_FAILURES = 2;

    private final Map<String, AtomicInteger> attemptsByKey = new ConcurrentHashMap<>();

    @CircuitBreaker(name = "notification-channel")
    public void send(String customerId, String deduplicationKey, String message) {
        if (customerId.startsWith("invalid-")) {
            throw new RecipientRejectedException("Recipient %s is not reachable".formatted(customerId));
        }
        if (customerId.startsWith("down-")) {
            throw new ChannelUnavailableException("Notification channel is down");
        }
        if (customerId.startsWith("flaky-")) {
            int attempt = attemptsByKey.computeIfAbsent(deduplicationKey, k -> new AtomicInteger()).incrementAndGet();
            if (attempt <= FLAKY_FAILURES) {
                throw new ChannelUnavailableException("Notification channel timed out (attempt %d)".formatted(attempt));
            }
        }
        log.info("Notification to {}: {}", customerId, message);
    }
}
