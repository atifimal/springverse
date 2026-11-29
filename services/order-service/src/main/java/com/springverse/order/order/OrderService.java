package com.springverse.order.order;

import com.springverse.common.error.NotFoundException;
import com.springverse.events.order.OrderCancelled;
import com.springverse.events.order.OrderCreated;
import com.springverse.order.order.OrderDtos.CreateOrderRequest;
import com.springverse.order.order.OrderDtos.OrderResponse;
import com.springverse.order.outbox.OutboxWriter;
import io.micrometer.observation.annotation.Observed;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Plain {@code @Transactional} here uses the <b>primary</b> (orders) transaction manager.
 *
 * <p><b>Transactional Outbox.</b> Every change also writes an event to the {@code outbox_events} table, in the
 * same transaction and the same database. Either both the order and its event are saved, or neither is. The
 * event reaches Kafka later through {@code OutboxRelay}.
 *
 * <p>Sending to Kafka directly from here would leave two failure windows: Kafka accepts the event but the
 * database commit fails (consumers hear about an order that does not exist), or the commit succeeds but the
 * send fails (the event is lost).
 *
 * <p><b>{@code @Observed}</b> wraps a method in a Micrometer <i>observation</i>. One observation feeds every
 * registered handler: it becomes a timer ({@code orders_create_seconds} in Prometheus) and a span in the trace
 * ("create order", a child of the HTTP request's span). Low-cardinality key values become tags on both.
 */
@Service
public class OrderService {

    private final OrderRepository orders;
    private final OutboxWriter outbox;

    public OrderService(OrderRepository orders, OutboxWriter outbox) {
        this.orders = orders;
        this.outbox = outbox;
    }

    @Transactional
    @Observed(name = "orders.create", contextualName = "create order")
    public OrderResponse create(CreateOrderRequest request) {
        Order order = new Order(request.customerId());
        request.items().forEach(item -> order.addItem(item.productId(), item.quantity(), item.unitPrice()));
        orders.save(order);

        outbox.write(new OrderCreated(
                UUID.randomUUID(),
                order.getId(),
                order.getCustomerId(),
                order.getTotalAmount(),
                order.getItems().stream()
                        .map(item -> new OrderCreated.Item(item.getProductId(), item.getQuantity(), item.getUnitPrice()))
                        .toList(),
                Instant.now()));
        return OrderResponse.from(order);
    }

    @Transactional(readOnly = true)
    public OrderResponse get(UUID id) {
        return OrderResponse.from(find(id));
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> findByCustomer(String customerId) {
        return orders.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()
                .map(OrderResponse::from)
                .toList();
    }

    @Transactional
    @Observed(name = "orders.cancel", contextualName = "cancel order")
    public OrderResponse cancel(UUID id) {
        Order order = find(id);
        order.cancel();
        outbox.write(new OrderCancelled(UUID.randomUUID(), id, order.getCustomerId(), Instant.now()));
        return OrderResponse.from(order);
    }

    private Order find(UUID id) {
        return orders.findWithItemsById(id).orElseThrow(() -> new NotFoundException("Order", id));
    }
}
