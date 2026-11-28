package com.springverse.analytics.ingest;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * What happens when writing a batch to ClickHouse fails.
 *
 * <p>notification-service sends failing records to retry topics and finally to a DLT, because one bad record
 * should not hold up the others. Here the typical failure is ClickHouse being unavailable, which affects
 * every record alike. Skipping records would leave permanent gaps in the statistics. So this consumer
 * <b>retries the same batch forever</b>, waiting 1 s, 2 s, 4 s ... up to 30 s between attempts, and simply
 * catches up once ClickHouse is back. Kafka keeps the backlog in the meantime.
 *
 * <p>Spring Boot plugs a {@link CommonErrorHandler} bean into the listener container automatically.
 */
@Configuration(proxyBeanMethods = false)
public class IngestErrorHandlingConfig {

    @Bean
    public CommonErrorHandler kafkaErrorHandler() {
        var backOff = new ExponentialBackOff(1_000, 2.0);
        backOff.setMaxInterval(30_000); // no max elapsed time or attempt limit: keep trying
        return new DefaultErrorHandler(backOff);
    }
}
