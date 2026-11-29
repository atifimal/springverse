package com.springverse.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.mockJwt;

/**
 * Routing and access rules, without Eureka, Keycloak or Docker:
 * <ul>
 *   <li>One small HTTP server stands in for all four services. Spring Cloud's "simple" discovery client
 *       (instances listed in properties) replaces Eureka, so {@code lb://order-service} resolves to it.</li>
 *   <li>{@code mockJwt()} puts an already-validated token into the request, with the roles a Keycloak token
 *       would have produced.</li>
 * </ul>
 * The stub answers {@code <service>:<path>}, which shows where the gateway sent the request.
 */
// Mock web environment: WebTestClient talks to the gateway in-process, which mockJwt() requires.
// The gateway still forwards to the stub over real HTTP.
@SpringBootTest
@AutoConfigureWebTestClient
class GatewayRoutingAndSecurityTest {

    static final HttpServer SERVICES = startStub();

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        String uri = "http://localhost:" + SERVICES.getAddress().getPort();
        for (String service : new String[]{"order-service", "product-service", "notification-service", "analytics-service"}) {
            registry.add("spring.cloud.discovery.client.simple.instances.%s[0].uri".formatted(service), () -> uri);
        }
    }

    @AfterAll
    static void stopStub() {
        SERVICES.stop(0);
    }

    @Autowired
    WebTestClient client;

    @Test
    void theCatalogueIsPublic() {
        client.get().uri("/api/products/1").exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("stub:/api/products/1");
    }

    @Test
    void ordersNeedAToken() {
        client.get().uri("/api/orders").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void aCustomerReachesOrderServiceAndCanReserveStock() {
        client.mutateWith(customer()).get().uri("/api/orders").exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("stub:/api/orders");

        client.mutateWith(customer()).post().uri("/api/products/1/reserve").exchange()
                .expectStatus().isOk();
    }

    @Test
    void aCustomerCannotChangeTheCatalogueOrSeeAnalytics() {
        client.mutateWith(customer()).post().uri("/api/products").exchange().expectStatus().isForbidden();
        client.mutateWith(customer()).get().uri("/api/analytics/summary").exchange().expectStatus().isForbidden();
        client.mutateWith(customer()).get().uri("/api/audit?entityId=1").exchange().expectStatus().isForbidden();
    }

    @Test
    void anAdminCanDoBoth() {
        client.mutateWith(admin()).post().uri("/api/products").exchange().expectStatus().isOk();
        client.mutateWith(admin()).get().uri("/api/analytics/summary").exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("stub:/api/analytics/summary");
    }

    @Test
    void theGatewayReplacesAClientSuppliedClientIdWithTheRealOne() {
        client.get().uri("/api/products/1").header("X-Client-Id", "someone-else").exchange()
                .expectStatus().isOk()
                .expectHeader().value("X-Seen-Client-Id", id -> assertThat(id).startsWith("ip:"));

        client.mutateWith(customer()).get().uri("/api/orders").header("X-Client-Id", "someone-else").exchange()
                .expectStatus().isOk()
                .expectHeader().value("X-Seen-Client-Id", id -> assertThat(id).startsWith("user:"));
    }

    @Test
    void healthIsPublic() {
        client.get().uri("/actuator/health").exchange().expectStatus().isOk();
    }

    private static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.JwtMutator customer() {
        return mockJwt().jwt(jwt -> jwt.claim("preferred_username", "alice"))
                .authorities(new SimpleGrantedAuthority("ROLE_customer"));
    }

    private static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.JwtMutator admin() {
        return mockJwt().jwt(jwt -> jwt.claim("preferred_username", "admin"))
                .authorities(new SimpleGrantedAuthority("ROLE_admin"));
    }

    private static HttpServer startStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                byte[] body = ("stub:" + exchange.getRequestURI().getPath()).getBytes(StandardCharsets.UTF_8);
                // Echo the client id the gateway passed on, so tests can check it.
                String clientId = exchange.getRequestHeaders().getFirst("X-Client-Id");
                exchange.getResponseHeaders().set("X-Seen-Client-Id", clientId == null ? "" : clientId);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
