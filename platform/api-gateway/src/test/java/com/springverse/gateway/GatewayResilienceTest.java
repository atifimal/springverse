package com.springverse.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.mockJwt;

/**
 * The routes' circuit breakers and the fallback, with small limits so the test is quick:
 * <ul>
 *   <li>order-service is a stub whose {@code /slow} path takes 800 ms, longer than the 300 ms time limit;</li>
 *   <li>notification-service and analytics-service are registered at addresses where nothing listens.</li>
 * </ul>
 * The limits are set through {@code resilience4j.*.configs.default}, which also proves that the gateway's
 * breakers pick up the shared Resilience4j configuration.
 */
@SpringBootTest(properties = {
        "resilience4j.circuitbreaker.configs.default.sliding-window-size=4",
        "resilience4j.circuitbreaker.configs.default.minimum-number-of-calls=4",
        "resilience4j.timelimiter.configs.default.timeout-duration=300ms"})
@AutoConfigureWebTestClient
class GatewayResilienceTest {

    static final HttpServer ORDERS = StubServer.start(800);

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.discovery.client.simple.instances.order-service[0].uri", () -> StubServer.uri(ORDERS));
        registry.add("spring.cloud.discovery.client.simple.instances.notification-service[0].uri", StubServer::deadUri);
        registry.add("spring.cloud.discovery.client.simple.instances.analytics-service[0].uri", StubServer::deadUri);
    }

    @AfterAll
    static void stopStub() {
        ORDERS.stop(0);
    }

    @Autowired
    WebTestClient client;

    @Test
    void aFastAnswerPassesThrough() {
        client.mutateWith(user()).get().uri("/api/orders").exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("stub:/api/orders");
    }

    @Test
    void aSlowServiceIsCutOffWith504() {
        client.mutateWith(user()).get().uri("/api/orders/slow").exchange()
                .expectStatus().isEqualTo(HttpStatus.GATEWAY_TIMEOUT)
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.detail").isEqualTo("order-service did not answer in time");
    }

    @Test
    void anUnreachableServiceGets503() {
        client.mutateWith(admin()).get().uri("/api/analytics/summary").exchange()
                .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                .expectBody().jsonPath("$.detail").isEqualTo("analytics-service is not available");
    }

    @Test
    void repeatedFailuresOpenTheBreakerAndTheServiceIsNoLongerCalled() {
        for (int i = 0; i < 4; i++) {
            client.mutateWith(user()).get().uri("/api/notifications").exchange()
                    .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        }

        client.mutateWith(user()).get().uri("/api/notifications").exchange()
                .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                .expectHeader().valueEquals(HttpHeaders.RETRY_AFTER, "10")
                .expectBody().jsonPath("$.detail")
                .isEqualTo("notification-service is failing; requests are paused for a few seconds (circuit breaker open)");
    }

    private static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.JwtMutator user() {
        return mockJwt().jwt(jwt -> jwt.claim("preferred_username", "alice"))
                .authorities(new SimpleGrantedAuthority("ROLE_customer"));
    }

    private static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.JwtMutator admin() {
        return mockJwt().jwt(jwt -> jwt.claim("preferred_username", "admin"))
                .authorities(new SimpleGrantedAuthority("ROLE_admin"));
    }
}
