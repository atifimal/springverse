package com.springverse.order;

import com.springverse.order.audit.AuditEntry;
import com.springverse.order.audit.AuditService;
import com.springverse.order.order.OrderDtos.CreateOrderRequest;
import com.springverse.order.order.OrderDtos.ItemRequest;
import com.springverse.order.order.OrderDtos.OrderResponse;
import com.springverse.order.order.OrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Checks that each kind of data lands in its own database. */
class MultiDataSourceIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    OrderService orderService;

    @Autowired
    AuditService auditService;

    @Autowired
    @Qualifier("ordersDataSource")
    DataSource ordersDataSource;

    @Autowired
    @Qualifier("auditDataSource")
    DataSource auditDataSource;

    @Test
    void ordersAndAuditEntriesAreWrittenToDifferentDatabases() {
        OrderResponse order = orderService.create(new CreateOrderRequest("customer-42",
                List.of(new ItemRequest("product-1", 3, new BigDecimal("9.99")))));
        orderService.cancel(order.id());

        assertThat(orderService.get(order.id()).totalAmount()).isEqualByComparingTo("29.97");

        // Audit entries arrive through outbox → Kafka → AuditEventListener, so they show up a little later.
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(auditService.history("Order", order.id().toString()))
                        .extracting(AuditEntry::getAction)
                        .containsExactly("CREATED", "CANCELLED"));

        // Each table exists only in its own database.
        assertThat(tables(ordersDataSource)).contains("orders", "order_items", "outbox_events").doesNotContain("audit_log");
        assertThat(tables(auditDataSource)).contains("audit_log").doesNotContain("orders");
    }

    private static List<String> tables(DataSource dataSource) {
        return new JdbcTemplate(dataSource).queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class);
    }
}
