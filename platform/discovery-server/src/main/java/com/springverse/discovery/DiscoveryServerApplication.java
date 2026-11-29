package com.springverse.discovery;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.netflix.eureka.server.EnableEurekaServer;

/**
 * Service registry. Every service registers itself here on startup under its {@code spring.application.name}
 * and sends a heartbeat every 30 s. The gateway asks the registry where "order-service" currently runs, so
 * instances can come and go without anyone editing host names. Dashboard: http://localhost:8761
 */
@SpringBootApplication
@EnableEurekaServer
public class DiscoveryServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(DiscoveryServerApplication.class, args);
    }
}
