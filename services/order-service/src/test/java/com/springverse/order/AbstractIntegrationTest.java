package com.springverse.order;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Shared setup for order-service integration tests:
 * <ul>
 *   <li>two real PostgreSQL containers, one per datasource (skipped when Docker is not available);</li>
 *   <li>an in-process Kafka broker from spring-kafka-test, which needs no Docker.</li>
 * </ul>
 * The containers are started once and reused by every subclass ("singleton containers"), and because all
 * subclasses share this configuration, Spring reuses one application context for all of them.
 */
@SpringBootTest(properties = "app.outbox.poll-interval-ms=100")
@EmbeddedKafka(partitions = 1, bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@Testcontainers(disabledWithoutDocker = true)
public abstract class AbstractIntegrationTest {

    static final PostgreSQLContainer ORDERS_DB = new PostgreSQLContainer("postgres:17-alpine").withDatabaseName("orders_db");
    static final PostgreSQLContainer AUDIT_DB = new PostgreSQLContainer("postgres:17-alpine").withDatabaseName("audit_db");

    @DynamicPropertySource
    static void datasources(DynamicPropertyRegistry registry) {
        ORDERS_DB.start();
        AUDIT_DB.start();
        register(registry, "orders", ORDERS_DB);
        register(registry, "audit", AUDIT_DB);
    }

    private static void register(DynamicPropertyRegistry registry, String name, PostgreSQLContainer db) {
        registry.add("app.datasource.%s.jdbc-url".formatted(name), db::getJdbcUrl);
        registry.add("app.datasource.%s.username".formatted(name), db::getUsername);
        registry.add("app.datasource.%s.password".formatted(name), db::getPassword);
    }
}
