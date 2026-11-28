package com.springverse.notification.consumer;

import com.springverse.events.order.OrderEvent;
import com.springverse.events.order.OrderTopics;
import com.springverse.notification.notification.NotificationService;
import com.springverse.notification.sender.RecipientRejectedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.BackOff;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

/**
 * <b>Non-blocking retries with retry topics.</b>
 *
 * <p>When handling a record throws, Spring Kafka does not retry it in place (which would stall the whole
 * partition). It publishes the record to a retry topic and moves on. A consumer on the retry topic waits for
 * the back-off delay and tries again. With the defaults below the record travels:
 * <pre>
 *   order-events → order-events-retry-1000 → order-events-retry-2000 → order-events-retry-4000 → order-events-dlt
 * </pre>
 * Topic names end in the delay, so they change if the back-off settings do.
 *
 * <p>{@link RecipientRejectedException} is excluded: retrying cannot fix a bad recipient, so such records go
 * straight to the dead letter topic (DLT). Deserialization errors are treated the same way by default.
 *
 * <p>Trade-off: once a record leaves for a retry topic, later events of the same order can overtake it. That
 * is fine for notifications. Where strict per-key ordering matters, use blocking retries instead
 * ({@code DefaultErrorHandler} with a back-off).
 */
@Component
public class OrderEventsListener {

    private static final Logger log = LoggerFactory.getLogger(OrderEventsListener.class);

    private final NotificationService notificationService;

    public OrderEventsListener(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @RetryableTopic(
            attempts = "${app.notifications.retry.attempts:4}",
            backOff = @BackOff(delayString = "${app.notifications.retry.delay-ms:1000}", multiplier = 2.0),
            exclude = RecipientRejectedException.class,
            numPartitions = "3",
            replicationFactor = "1")
    @KafkaListener(topics = OrderTopics.ORDER_EVENTS, groupId = "notification-service")
    public void on(OrderEvent event, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        log.info("Received {} for order {} from {}", event.getClass().getSimpleName(), event.orderId(), topic);
        notificationService.handle(event);
    }

    /**
     * Last stop. Here the failure is recorded so someone can look at it; it could also raise an alert.
     *
     * <p>Records forwarded by the retry machinery carry diagnostic headers: {@code kafka_exception-message},
     * {@code kafka_exception-cause-fqcn}, {@code kafka_exception-stacktrace}, {@code kafka_original-topic},
     * {@code kafka_original-offset}, {@code retry_topic-attempts} and more.
     */
    @DltHandler
    public void onDeadLetter(OrderEvent event,
                             @Header(name = KafkaHeaders.EXCEPTION_MESSAGE, required = false) String error,
                             @Header(name = KafkaHeaders.EXCEPTION_CAUSE_FQCN, required = false) String cause) {
        log.error("Giving up on event {} for order {}: {} ({})", event.eventId(), event.orderId(), error, cause);
        notificationService.recordFailure(event, error);
    }
}
