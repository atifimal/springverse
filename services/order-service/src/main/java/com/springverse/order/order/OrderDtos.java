package com.springverse.order.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Request and response shapes of the order API. Entities never leave the service layer. */
public final class OrderDtos {

    private OrderDtos() {
    }

    /**
     * @param customerId ignored for customers (taken from their token); an admin may set it to order for
     *                   someone else
     */
    public record CreateOrderRequest(
            String customerId,
            @NotEmpty List<@Valid ItemRequest> items) {

        public CreateOrderRequest withCustomerId(String customerId) {
            return new CreateOrderRequest(customerId, items);
        }
    }

    public record ItemRequest(
            @NotBlank String productId,
            @Min(1) int quantity,
            @NotNull @DecimalMin(value = "0.0", inclusive = false) BigDecimal unitPrice) {
    }

    public record OrderResponse(
            UUID id,
            String customerId,
            OrderStatus status,
            BigDecimal totalAmount,
            Instant createdAt,
            List<ItemResponse> items) {

        static OrderResponse from(Order order) {
            return new OrderResponse(
                    order.getId(),
                    order.getCustomerId(),
                    order.getStatus(),
                    order.getTotalAmount(),
                    order.getCreatedAt(),
                    order.getItems().stream()
                            .map(item -> new ItemResponse(item.getProductId(), item.getQuantity(), item.getUnitPrice()))
                            .toList());
        }
    }

    public record ItemResponse(String productId, int quantity, BigDecimal unitPrice) {
    }
}
