package com.springverse.order.order;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderTest {

    @Test
    void totalIsTheSumOfItemPricesTimesQuantities() {
        Order order = new Order("customer-1");
        order.addItem("p-1", 2, new BigDecimal("10.50"));
        order.addItem("p-2", 1, new BigDecimal("4.00"));

        assertThat(order.getTotalAmount()).isEqualByComparingTo("25.00");
        assertThat(order.getItems()).hasSize(2);
    }

    @Test
    void anOrderCannotBeCancelledTwice() {
        Order order = new Order("customer-1");
        order.cancel();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThatThrownBy(order::cancel).isInstanceOf(IllegalStateException.class);
    }
}
