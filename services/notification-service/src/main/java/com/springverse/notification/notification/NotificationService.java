package com.springverse.notification.notification;

import com.springverse.events.order.OrderCancelled;
import com.springverse.events.order.OrderCreated;
import com.springverse.events.order.OrderEvent;
import com.springverse.notification.sender.NotificationSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository repository;
    private final NotificationSender sender;

    public NotificationService(NotificationRepository repository, NotificationSender sender) {
        this.repository = repository;
        this.sender = sender;
    }

    /**
     * <b>Idempotent consumer.</b> The row is inserted first, then the notification is sent, all in one
     * transaction:
     * <ul>
     *   <li>already handled → the insert does nothing and the event is skipped;</li>
     *   <li>sending fails → the transaction rolls back, the row disappears, and the retry starts clean.</li>
     * </ul>
     * One gap remains: if sending succeeds but the commit fails, the retry sends again. Exactly-once delivery to
     * an outside system is not possible in general; at-least-once with duplicate detection is the usual answer.
     */
    @Transactional
    public void handle(OrderEvent event) {
        String message = messageFor(event);
        if (!repository.insertIfAbsent(event, message, NotificationStatus.SENT, null)) {
            log.info("Event {} was already handled, skipping", event.eventId());
            return;
        }
        sender.send(event.customerId(), event.eventId().toString(), message);
    }

    @Transactional
    public void recordFailure(OrderEvent event, String error) {
        repository.insertIfAbsent(event, messageFor(event), NotificationStatus.FAILED, error);
    }

    public List<Notification> findByCustomer(String customerId) {
        return repository.findByCustomer(customerId);
    }

    private static String messageFor(OrderEvent event) {
        return switch (event) {
            case OrderCreated created -> "Your order %s was received. Total: %s".formatted(created.orderId(), created.totalAmount());
            case OrderCancelled cancelled -> "Your order %s was cancelled.".formatted(cancelled.orderId());
        };
    }
}
