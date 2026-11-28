package com.springverse.order.config.kafka;

import com.springverse.events.order.OrderTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Producer and consumer settings are in {@code application.yml} under {@code spring.kafka}. This class only
 * declares the topic order-service owns. Spring Boot's {@code KafkaAdmin} creates it on startup if missing.
 *
 * <p>{@link EnableScheduling} is here because the outbox relay is a scheduled job.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class KafkaConfig {

    @Bean
    public NewTopic orderEventsTopic() {
        return TopicBuilder.name(OrderTopics.ORDER_EVENTS)
                .partitions(3)
                .replicas(1)
                .build();
    }
}
