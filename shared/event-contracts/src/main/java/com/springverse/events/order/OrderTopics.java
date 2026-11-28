package com.springverse.events.order;

public final class OrderTopics {

    /**
     * Every order event, keyed by order id. One topic for all event types keeps the events of a single order
     * in one partition, so consumers see them in the order they happened.
     */
    public static final String ORDER_EVENTS = "order-events";

    private OrderTopics() {
    }
}
