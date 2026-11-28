package com.springverse.order;

import com.springverse.events.order.OrderCreated;
import com.springverse.events.order.OrderTopics;
import com.springverse.order.audit.AuditEventListener;
import com.springverse.order.audit.AuditService;
import com.springverse.order.order.OrderDtos.CreateOrderRequest;
import com.springverse.order.order.OrderDtos.ItemRequest;
import com.springverse.order.order.OrderDtos.OrderResponse;
import com.springverse.order.order.OrderService;
import com.springverse.order.outbox.OutboxRepository;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.utils.KafkaTestUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class OrderEventsIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    OrderService orderService;

    @Autowired
    OutboxRepository outboxRepository;

    @Autowired
    AuditEventListener auditEventListener;

    @Autowired
    AuditService auditService;

    @Autowired
    EmbeddedKafkaBroker broker;

    @Test
    void creatingAnOrderPublishesAnOrderCreatedEventThroughTheOutbox() {
        OrderResponse order = orderService.create(new CreateOrderRequest("customer-7",
                List.of(new ItemRequest("product-9", 1, new BigDecimal("15.00")))));

        // The relay marks the outbox row as published once Kafka has acknowledged it.
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(outboxRepository.findAll())
                        .filteredOn(event -> event.getAggregateId().equals(order.id().toString()))
                        .singleElement()
                        .satisfies(event -> assertThat(event.getPublishedAt()).isNotNull()));

        try (Consumer<String, String> consumer = rawConsumer()) {
            consumer.subscribe(List.of(OrderTopics.ORDER_EVENTS));
            ConsumerRecord<String, String> record = await().atMost(Duration.ofSeconds(15))
                    .until(() -> find(consumer, order.id().toString()), r -> r != null);

            assertThat(record.value())
                    .contains("\"type\":\"OrderCreated\"")
                    .contains("\"customerId\":\"customer-7\"");
        }
    }

    @Test
    void aRedeliveredEventIsAuditedOnlyOnce() {
        var event = new OrderCreated(UUID.randomUUID(), UUID.randomUUID(), "customer-1",
                new BigDecimal("1.00"), List.of(), Instant.now());

        auditEventListener.on(event);
        auditEventListener.on(event); // the same event again, as after a consumer restart

        assertThat(auditService.history("Order", event.orderId().toString())).hasSize(1);
    }

    private Consumer<String, String> rawConsumer() {
        var props = KafkaTestUtils.consumerProps(broker, "test-" + UUID.randomUUID(), false);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        return new DefaultKafkaConsumerFactory<>(props, new StringDeserializer(), new StringDeserializer())
                .createConsumer();
    }

    private static ConsumerRecord<String, String> find(Consumer<String, String> consumer, String key) {
        var records = KafkaTestUtils.getRecords(consumer, Duration.ofSeconds(1));
        return StreamSupport.stream(records.spliterator(), false)
                .filter(r -> key.equals(r.key()))
                .findFirst()
                .orElse(null);
    }
}
