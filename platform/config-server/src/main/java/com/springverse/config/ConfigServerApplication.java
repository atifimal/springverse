package com.springverse.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.config.server.EnableConfigServer;

/**
 * Serves configuration to the other services over HTTP. A service asks for
 * {@code /{application}/{profile}} (e.g. {@code /order-service/default}) and gets back, in order of precedence:
 * <ol>
 *   <li>{@code config-repo/order-service.yml}: settings for that service only;</li>
 *   <li>{@code config-repo/application.yml}: settings shared by every service.</li>
 * </ol>
 * The service's own {@code application.yml} has the lowest precedence, so it holds defaults that let the
 * service run (and be tested) without the config server.
 */
@SpringBootApplication
@EnableConfigServer
public class ConfigServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(ConfigServerApplication.class, args);
    }
}
