package com.springverse.notification.sender;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.springboot.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code @CircuitBreaker} on {@link NotificationSender}, with only the beans it needs: the sender, Spring AOP
 * and the Resilience4j auto-configuration. The settings are read from {@code application.yml} as in production
 * (open when half of the last 10 calls failed, at least 5 calls).
 */
@SpringBootTest(classes = NotificationSender.class, properties = {
        "spring.cloud.config.enabled=false",
        "eureka.client.enabled=false"})
@ImportAutoConfiguration({AopAutoConfiguration.class, CircuitBreakerAutoConfiguration.class})
class NotificationSenderCircuitBreakerTest {

    @Autowired
    NotificationSender sender;

    @Autowired
    CircuitBreakerRegistry registry;

    CircuitBreaker breaker;

    @BeforeEach
    void resetBreaker() {
        breaker = registry.circuitBreaker("notification-channel");
        breaker.reset();
    }

    @Test
    void repeatedChannelFailuresOpenTheBreakerAndLaterSendsFailFast() {
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> sender.send("down-1", "key", "hello")).isInstanceOf(ChannelUnavailableException.class);
        }

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        // Even a healthy recipient is not attempted now: the provider gets time to recover.
        assertThatThrownBy(() -> sender.send("customer-1", "key-2", "hello")).isInstanceOf(CallNotPermittedException.class);
    }

    @Test
    void rejectedRecipientsDoNotCountAsChannelFailures() {
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> sender.send("invalid-1", "key", "hello")).isInstanceOf(RecipientRejectedException.class);
        }

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        sender.send("customer-1", "key-2", "hello");
    }
}
