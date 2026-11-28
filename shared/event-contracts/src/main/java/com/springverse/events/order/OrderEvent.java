package com.springverse.events.order;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.time.Instant;
import java.util.UUID;

/**
 * Base type of everything published to {@link OrderTopics#ORDER_EVENTS}.
 *
 * <p>The JSON carries a {@code "type"} field ({@code "OrderCreated"}, {@code "OrderCancelled"}), so a consumer
 * can deserialize straight to {@code OrderEvent} and get the right record back. Because the interface is
 * {@code sealed}, a {@code switch} over the event types is checked for completeness by the compiler.
 *
 * <p>{@link #eventId()} is unique per event and is what consumers use to drop duplicates.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = OrderCreated.class, name = "OrderCreated"),
        @JsonSubTypes.Type(value = OrderCancelled.class, name = "OrderCancelled")
})
public sealed interface OrderEvent permits OrderCreated, OrderCancelled {

    UUID eventId();

    UUID orderId();

    String customerId();

    Instant occurredAt();
}
