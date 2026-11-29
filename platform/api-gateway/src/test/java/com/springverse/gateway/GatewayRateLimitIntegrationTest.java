package com.springverse.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.mockJwt;

/**
 * The gateway's {@code RequestRateLimiter} against a real Redis (Testcontainers; skipped without Docker).
 * The other gateway tests run without Redis, where the limiter lets everything through, so only this test shows
 * the 429. The bucket is shrunk to 3 requests, refilled at 1 per second.
 *
 * <p>Lists in Spring configuration are replaced as a whole, not merged, so the test declares the complete
 * default filter rather than overriding two of its arguments.
 */
@SpringBootTest(properties = {
        "spring.cloud.gateway.server.webflux.default-filters[0].name=RequestRateLimiter",
        "spring.cloud.gateway.server.webflux.default-filters[0].args[key-resolver]=#{@clientKeyResolver}",
        "spring.cloud.gateway.server.webflux.default-filters[0].args[redis-rate-limiter.replenishRate]=1",
        "spring.cloud.gateway.server.webflux.default-filters[0].args[redis-rate-limiter.burstCapacity]=3",
        "spring.cloud.gateway.server.webflux.default-filters[0].args[redis-rate-limiter.requestedTokens]=1"})
@AutoConfigureWebTestClient
@Testcontainers(disabledWithoutDocker = true)
class GatewayRateLimitIntegrationTest {

    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);
    static final HttpServer PRODUCTS = StubServer.start(0);

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        REDIS.start();
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.cloud.discovery.client.simple.instances.product-service[0].uri", () -> StubServer.uri(PRODUCTS));
    }

    @AfterAll
    static void stopStub() {
        PRODUCTS.stop(0);
    }

    @Autowired
    WebTestClient client;

    @Test
    void aClientOverItsBudgetGets429AndOtherClientsAreNotAffected() {
        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            statuses.add(client.get().uri("/api/products/1").exchange()
                    .expectHeader().exists("X-RateLimit-Remaining")
                    .returnResult(String.class).getStatus().value());
        }
        assertThat(statuses).startsWith(200, 200, 200).contains(HttpStatus.TOO_MANY_REQUESTS.value());

        // A logged-in user has a bucket of their own ("user:alice" instead of the anonymous caller's IP).
        client.mutateWith(mockJwt().jwt(jwt -> jwt.claim("preferred_username", "alice"))
                        .authorities(new SimpleGrantedAuthority("ROLE_customer")))
                .get().uri("/api/products/1").exchange()
                .expectStatus().isOk();
    }
}
