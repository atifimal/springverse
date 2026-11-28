package com.springverse.analytics;

import com.springverse.analytics.ingest.ClickHouseWriter;
import com.springverse.analytics.query.AnalyticsRepository;
import com.springverse.analytics.query.AnalyticsRepository.Summary;
import com.springverse.events.order.OrderCreated;
import com.springverse.events.order.OrderEvent;
import com.springverse.events.order.OrderTopics;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Everything except ClickHouse itself, so it runs without Docker: the Kafka batch listener on an in-process
 * broker, deserialization, skipping an unreadable record, and the REST layer. The ClickHouse writer and the
 * query repository are replaced by mocks; the schema script is switched off.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.sql.init.mode=never")
@EmbeddedKafka(partitions = 1, bootstrapServersProperty = "spring.kafka.bootstrap-servers")
class IngestionWithoutClickHouseTest {

    @MockitoBean
    ClickHouseWriter writer;

    @MockitoBean
    AnalyticsRepository repository;

    @Autowired
    EmbeddedKafkaBroker broker;

    @LocalServerPort
    int port;

    @Test
    @SuppressWarnings("unchecked")
    void eventsArriveInBatchesAndAnUnreadableRecordIsSkipped() {
        List<UUID> sent = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var template = jsonTemplate();
        sent.forEach(id -> template.send(OrderTopics.ORDER_EVENTS, id.toString(), toJson(id)));
        template.send(OrderTopics.ORDER_EVENTS, "garbage", "{ this is not json");
        template.flush();

        ArgumentCaptor<List<OrderEvent>> batches = ArgumentCaptor.forClass(List.class);
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            verify(writer, atLeastOnce()).write(batches.capture());
            assertThat(batches.getAllValues().stream().flatMap(List::stream).map(OrderEvent::eventId))
                    .containsAll(sent);
        });
        // The garbage record never reaches the writer: every element is a real event.
        assertThat(batches.getAllValues().stream().flatMap(List::stream)).doesNotContainNull();
    }

    @Test
    void theSummaryEndpointComputesTheAverageAndValidatesParameters() throws Exception {
        when(repository.summary(anyInt())).thenReturn(new Summary(5, 1, new BigDecimal("100.00"), 3));

        HttpResponse<String> ok = get("/api/analytics/summary?days=7");
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(ok.body()).contains("\"averageOrderValue\":25.00");

        assertThat(get("/api/analytics/summary?days=0").statusCode()).isEqualTo(400);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** Sends raw strings, as order-service's outbox relay does. */
    private KafkaTemplate<String, String> jsonTemplate() {
        var props = KafkaTestUtils.producerProps(broker);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        return new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(props));
    }

    private static String toJson(UUID eventId) {
        var event = new OrderCreated(eventId, UUID.randomUUID(), "c1", new BigDecimal("10.00"),
                List.of(new OrderCreated.Item("p1", 1, new BigDecimal("10.00"))), Instant.now());
        return """
                {"type":"OrderCreated","eventId":"%s","orderId":"%s","customerId":"c1","totalAmount":10.00,
                 "items":[{"productId":"p1","quantity":1,"unitPrice":10.00}],"occurredAt":"%s"}"""
                .formatted(event.eventId(), event.orderId(), event.occurredAt());
    }
}
