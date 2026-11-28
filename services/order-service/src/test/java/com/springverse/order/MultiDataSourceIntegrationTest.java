package com.springverse.order;

import com.springverse.order.audit.AuditService;
import com.springverse.order.order.OrderDtos.CreateOrderRequest;
import com.springverse.order.order.OrderDtos.ItemRequest;
import com.springverse.order.order.OrderDtos.OrderResponse;
import com.springverse.order.order.OrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts two real PostgreSQL containers, one per datasource, and checks that each kind of data lands in its
 * own database. Skipped when Docker is not available.
 */
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class MultiDataSourceIntegrationTest {

    @Container
    static final PostgreSQLContainer ORDERS_DB = new PostgreSQLContainer("postgres:17-alpine").withDatabaseName("orders_db");

    @Container
    static final PostgreSQLContainer AUDIT_DB = new PostgreSQLContainer("postgres:17-alpine").withDatabaseName("audit_db");

    @DynamicPropertySource
    static void datasources(DynamicPropertyRegistry registry) {
        register(registry, "orders", ORDERS_DB);
        register(registry, "audit", AUDIT_DB);
    }

    private static void register(DynamicPropertyRegistry registry, String name, PostgreSQLContainer db) {
        registry.add("app.datasource.%s.jdbc-url".formatted(name), db::getJdbcUrl);
        registry.add("app.datasource.%s.username".formatted(name), db::getUsername);
        registry.add("app.datasource.%s.password".formatted(name), db::getPassword);
    }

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
        assertThat(auditService.history("Order", order.id().toString()))
                .extracting("action")
                .containsExactly("CREATED", "CANCELLED");

        // Each table exists only in its own database.
        assertThat(tables(ordersDataSource)).contains("orders", "order_items").doesNotContain("audit_log");
        assertThat(tables(auditDataSource)).contains("audit_log").doesNotContain("orders");
    }

    private static List<String> tables(DataSource dataSource) {
        return new JdbcTemplate(dataSource).queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class);
    }
}
