package com.springverse.notification;

import com.springverse.events.order.OrderCreated;
import com.springverse.events.order.OrderEvent;
import com.springverse.events.order.OrderTopics;
import com.springverse.notification.notification.Notification;
import com.springverse.notification.notification.NotificationService;
import com.springverse.notification.notification.NotificationStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Sends order events to an in-process Kafka broker and checks how notification-service reacts: normal
 * delivery, a duplicate, a temporary failure recovered by a retry topic, and failures that end in the DLT.
 * Retry delays are shortened to keep the test fast. Skipped when Docker (for PostgreSQL) is not available.
 */
@SpringBootTest(properties = {
        "app.notifications.retry.delay-ms=200",
        // These tests fail on purpose a lot. Keep the circuit breaker closed so one test cannot open it for the
        // next; NotificationSenderCircuitBreakerTest covers the breaker itself.
        "resilience4j.circuitbreaker.instances.notification-channel.minimum-number-of-calls=1000"})
@EmbeddedKafka(partitions = 1, bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@Testcontainers(disabledWithoutDocker = true)
class OrderEventsListenerIntegrationTest {

    static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:17-alpine").withDatabaseName("notification_db");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        DB.start();
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
    }

    @Autowired
    KafkaTemplate<String, OrderEvent> kafkaTemplate;

    @Autowired
    NotificationService notificationService;

    @Test
    void anOrderEventIsTurnedIntoASentNotification() {
        String customer = "customer-" + UUID.randomUUID();
        publish(orderCreated(customer));

        assertEventually(customer, NotificationStatus.SENT);
    }

    @Test
    void aDuplicateEventIsHandledOnlyOnce() {
        String customer = "customer-" + UUID.randomUUID();
        OrderCreated event = orderCreated(customer);
        publish(event);
        publish(event);

        assertEventually(customer, NotificationStatus.SENT);
        // Give the second copy time to be consumed, then make sure it did not create a second row.
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(notificationService.findByCustomer(customer)).hasSize(1));
    }

    @Test
    void aTemporaryFailureIsRecoveredByARetryTopic() {
        String customer = "flaky-" + UUID.randomUUID(); // fails twice, then succeeds
        publish(orderCreated(customer));

        assertEventually(customer, NotificationStatus.SENT);
    }

    @Test
    void aPermanentFailureGoesStraightToTheDeadLetterTopic() {
        String customer = "invalid-" + UUID.randomUUID();
        publish(orderCreated(customer));

        Notification failed = assertEventually(customer, NotificationStatus.FAILED);
        assertThat(failed.error()).contains("not reachable");
    }

    @Test
    void retriesRunOutAndTheEventEndsUpInTheDeadLetterTopic() {
        String customer = "down-" + UUID.randomUUID();
        publish(orderCreated(customer));

        Notification failed = assertEventually(customer, NotificationStatus.FAILED);
        assertThat(failed.error()).contains("channel is down");
    }

    private void publish(OrderEvent event) {
        kafkaTemplate.send(OrderTopics.ORDER_EVENTS, event.orderId().toString(), event).join();
    }

    private Notification assertEventually(String customer, NotificationStatus status) {
        return await().atMost(Duration.ofSeconds(30)).until(
                () -> notificationService.findByCustomer(customer),
                rows -> rows.size() == 1 && rows.getFirst().status() == status).getFirst();
    }

    private static OrderCreated orderCreated(String customerId) {
        return new OrderCreated(UUID.randomUUID(), UUID.randomUUID(), customerId, new BigDecimal("42.00"),
                List.of(new OrderCreated.Item("product-1", 2, new BigDecimal("21.00"))), Instant.now());
    }
}
