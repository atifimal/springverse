package com.springverse.order.order;

import com.springverse.common.error.NotFoundException;
import com.springverse.order.config.security.CurrentUser;
import com.springverse.order.order.OrderDtos.CreateOrderRequest;
import com.springverse.order.order.OrderDtos.OrderResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.List;
import java.util.UUID;

/**
 * Ownership rules, which need data and therefore cannot be expressed as URL rules at the gateway:
 * <ul>
 *   <li>a customer orders for themselves: the customer id comes from the token, not from the request body;</li>
 *   <li>a customer sees and cancels only their own orders; someone else's order looks like it does not exist
 *       (404 rather than 403, so order ids cannot be probed);</li>
 *   <li>an admin may act for any customer.</li>
 * </ul>
 * The service layer below knows nothing about users; it is called the same way by tests and other code.
 */
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    public ResponseEntity<OrderResponse> create(@Valid @RequestBody CreateOrderRequest request, Authentication authentication) {
        CurrentUser user = CurrentUser.from(authentication);
        String customerId = user.admin() && request.customerId() != null ? request.customerId() : user.username();

        OrderResponse created = orderService.create(request.withCustomerId(customerId));
        var location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(created);
    }

    @GetMapping("/{id}")
    public OrderResponse get(@PathVariable UUID id, Authentication authentication) {
        return findAccessible(id, CurrentUser.from(authentication));
    }

    /** Customers get their own orders; admins pass {@code customerId} to look at anyone's. */
    @GetMapping
    public List<OrderResponse> findByCustomer(@RequestParam(required = false) String customerId, Authentication authentication) {
        CurrentUser user = CurrentUser.from(authentication);
        String effectiveCustomer = user.admin() && customerId != null ? customerId : user.username();
        return orderService.findByCustomer(effectiveCustomer);
    }

    @PostMapping("/{id}/cancel")
    public OrderResponse cancel(@PathVariable UUID id, Authentication authentication) {
        findAccessible(id, CurrentUser.from(authentication));
        return orderService.cancel(id);
    }

    private OrderResponse findAccessible(UUID id, CurrentUser user) {
        OrderResponse order = orderService.get(id);
        if (!user.mayAccess(order.customerId())) {
            throw new NotFoundException("Order", id);
        }
        return order;
    }
}
