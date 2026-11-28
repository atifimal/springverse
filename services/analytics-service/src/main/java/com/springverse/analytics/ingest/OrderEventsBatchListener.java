package com.springverse.analytics.ingest;

import com.springverse.events.order.OrderEvent;
import com.springverse.events.order.OrderTopics;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * A <b>batch listener</b>: it receives everything one poll returned (up to {@code max-poll-records}) and writes
 * it to ClickHouse in one go. Offsets are committed after the method returns, so a failed write means the
 * whole batch is delivered again (see {@link IngestErrorHandlingConfig}).
 *
 * <p>This is the third consumer group on {@code order-events}, next to order-service's audit and
 * notification-service. Each group reads the topic independently and keeps its own position.
 */
@Component
public class OrderEventsBatchListener {

    private static final Logger log = LoggerFactory.getLogger(OrderEventsBatchListener.class);

    private final ClickHouseWriter writer;

    public OrderEventsBatchListener(ClickHouseWriter writer) {
        this.writer = writer;
    }

    @KafkaListener(topics = OrderTopics.ORDER_EVENTS)
    public void onBatch(List<ConsumerRecord<String, OrderEvent>> records) {
        List<OrderEvent> events = records.stream()
                .filter(record -> {
                    // ErrorHandlingDeserializer hands over null for a record it could not parse.
                    if (record.value() == null) {
                        log.warn("Skipping unreadable record {}-{}@{}", record.topic(), record.partition(), record.offset());
                        return false;
                    }
                    return true;
                })
                .map(ConsumerRecord::value)
                .toList();
        writer.write(events);
    }
}
