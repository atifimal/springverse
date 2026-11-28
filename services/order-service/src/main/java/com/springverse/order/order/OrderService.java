package com.springverse.order.order;

import com.springverse.common.error.NotFoundException;
import com.springverse.order.audit.AuditService;
import com.springverse.order.order.OrderDtos.CreateOrderRequest;
import com.springverse.order.order.OrderDtos.OrderResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Plain {@code @Transactional} here uses the <b>primary</b> (orders) transaction manager.
 *
 * <p>Each write also records an audit entry in the <i>other</i> database. The two databases do not share a
 * transaction: the audit entry commits on its own, before the order does. If the order transaction then rolls
 * back, the audit entry stays. Phase 3 replaces this with the Transactional Outbox pattern, which removes
 * the gap.
 */
@Service
public class OrderService {

    private final OrderRepository orders;
    private final AuditService audit;

    public OrderService(OrderRepository orders, AuditService audit) {
        this.orders = orders;
        this.audit = audit;
    }

    @Transactional
    public OrderResponse create(CreateOrderRequest request) {
        Order order = new Order(request.customerId());
        request.items().forEach(item -> order.addItem(item.productId(), item.quantity(), item.unitPrice()));
        orders.save(order);

        audit.record("Order", order.getId().toString(), "CREATED",
                "customer=%s total=%s".formatted(order.getCustomerId(), order.getTotalAmount()));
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
    public OrderResponse cancel(UUID id) {
        Order order = find(id);
        order.cancel();
        audit.record("Order", id.toString(), "CANCELLED", null);
        return OrderResponse.from(order);
    }

    private Order find(UUID id) {
        return orders.findWithItemsById(id).orElseThrow(() -> new NotFoundException("Order", id));
    }
}
