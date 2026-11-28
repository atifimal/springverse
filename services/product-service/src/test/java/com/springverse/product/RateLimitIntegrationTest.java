package com.springverse.product;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.rate-limit.requests=3", "app.rate-limit.window=1m"})
class RateLimitIntegrationTest extends AbstractIntegrationTest {

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void theFourthRequestInTheWindowIsRejected() throws Exception {
        String client = "client-" + UUID.randomUUID();

        for (int i = 1; i <= 3; i++) {
            HttpResponse<String> ok = call(client);
            assertThat(ok.statusCode()).isEqualTo(200);
            assertThat(ok.headers().firstValue("X-RateLimit-Remaining")).hasValue(String.valueOf(3 - i));
        }

        HttpResponse<String> rejected = call(client);
        assertThat(rejected.statusCode()).isEqualTo(429);
        assertThat(rejected.headers().firstValue("Retry-After")).isPresent();

        // Limits are per client: someone else is still allowed.
        assertThat(call("client-" + UUID.randomUUID()).statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> call(String clientId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/products?category=audio"))
                .header("X-Client-Id", clientId)
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
