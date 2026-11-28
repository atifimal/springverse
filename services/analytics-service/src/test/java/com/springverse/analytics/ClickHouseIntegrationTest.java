package com.springverse.analytics;

import com.springverse.analytics.ingest.ClickHouseWriter;
import com.springverse.analytics.query.AnalyticsRepository;
import com.springverse.events.order.OrderCancelled;
import com.springverse.events.order.OrderCreated;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.clickhouse.ClickHouseContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Against a real ClickHouse: schema creation, batch inserts, the materialized view, FINAL and the queries.
 * Skipped when Docker is not available. Kafka is in-process but unused here; the writer is called directly so
 * each test controls exactly which rows exist.
 */
@SpringBootTest
@EmbeddedKafka(partitions = 1, bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@Testcontainers(disabledWithoutDocker = true)
class ClickHouseIntegrationTest {

    static final ClickHouseContainer CLICKHOUSE = new ClickHouseContainer("clickhouse/clickhouse-server:26.3-alpine")
            .withDatabaseName("analytics");

    @DynamicPropertySource
    static void clickhouse(DynamicPropertyRegistry registry) {
        CLICKHOUSE.start();
        registry.add("spring.datasource.url", CLICKHOUSE::getJdbcUrl);
        registry.add("spring.datasource.username", CLICKHOUSE::getUsername);
        registry.add("spring.datasource.password", CLICKHOUSE::getPassword);
    }

    @Autowired
    ClickHouseWriter writer;

    @Autowired
    AnalyticsRepository repository;

    @Test
    void salesFiguresAreAggregatedAndCancelledOrdersAreExcluded() {
        String product = "product-" + UUID.randomUUID();
        var kept = created(product, 2, "10.00");
        var cancelledOrder = created(product, 1, "10.00");
        writer.write(List.of(kept, cancelledOrder,
                new OrderCancelled(UUID.randomUUID(), cancelledOrder.orderId(), "c1", Instant.now())));

        var top = repository.topProducts(1, 100);
        assertThat(top).filteredOn(p -> p.productId().equals(product)).singleElement().satisfies(p -> {
            assertThat(p.units()).isEqualTo(2);              // the cancelled order's unit is not counted
            assertThat(p.revenue()).isEqualByComparingTo("20.00");
            assertThat(p.orders()).isEqualTo(1);
        });

        var today = repository.dailySales(1);
        assertThat(today).isNotEmpty();
        assertThat(today.getLast().cancellations()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void theExactSummaryIgnoresARedeliveredEvent() {
        var before = repository.summary(1);
        var event = created("product-" + UUID.randomUUID(), 1, "5.00");

        writer.write(List.of(event));
        writer.write(List.of(event)); // the same event again, as after a Kafka redelivery

        var after = repository.summary(1);
        assertThat(after.orders() - before.orders()).isEqualTo(1); // FINAL collapses the duplicate
        assertThat(after.netRevenue().subtract(before.netRevenue())).isEqualByComparingTo("5.00");
    }

    private static OrderCreated created(String productId, int quantity, String unitPrice) {
        BigDecimal price = new BigDecimal(unitPrice);
        return new OrderCreated(UUID.randomUUID(), UUID.randomUUID(), "c1", price.multiply(BigDecimal.valueOf(quantity)),
                List.of(new OrderCreated.Item(productId, quantity, price)), Instant.now());
    }
}
