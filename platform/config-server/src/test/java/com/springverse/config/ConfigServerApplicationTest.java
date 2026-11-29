package com.springverse.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** Serves the real config-repo folder of this repository (tests run from the module directory). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.cloud.config.server.native.search-locations=file:../../config-repo")
class ConfigServerApplicationTest {

    @LocalServerPort
    int port;

    @Test
    void aServiceGetsItsOwnFileAndTheSharedFileInOrderOfPrecedence() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/order-service/default")).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        String body = response.body();
        assertThat(body).contains("order-service.yml").contains("application.yml");
        assertThat(body.indexOf("order-service.yml")).isLessThan(body.indexOf("application.yml"));
    }
}
