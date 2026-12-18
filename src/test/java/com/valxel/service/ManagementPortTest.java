package com.valxel.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Probes and metrics are on the internal management port, open to the platform; the API port
 * serves only the API.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "management.server.port=0")
class ManagementPortTest {

    @MockitoBean
    JwtDecoder jwtDecoder;

    @Autowired
    Environment env;

    private final HttpClient http = HttpClient.newHttpClient();

    private String body(String port, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + env.getProperty(port) + path)).build(),
                        HttpResponse.BodyHandlers.ofString())
                .body();
    }

    private int get(String port, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + env.getProperty(port) + path)).build(),
                        HttpResponse.BodyHandlers.discarding())
                .statusCode();
    }

    @Test
    void healthAndMetricsAreOnTheManagementPortOnly() throws Exception {
        assertThat(get("local.management.port", "/actuator/health/liveness")).isEqualTo(200);
        assertThat(get("local.management.port", "/actuator/prometheus")).isEqualTo(200);
        assertThat(get("local.server.port", "/actuator/prometheus")).isIn(401, 403, 404);
        assertThat(get("local.server.port", "/api/v1/probes?name=Ada")).isEqualTo(401);
    }

    /**
     * Requests by status, in the buckets the Python templates use too (http_metrics.py). The request
     * is turned away by sign-in before routing, so Spring labels it uri="UNKNOWN"; routed requests
     * carry their route.
     */
    @Test
    void requestsAreMeasuredInTheSharedBuckets() throws Exception {
        get("local.server.port", "/api/v1/probes?name=Ada");
        String metrics = body("local.management.port", "/actuator/prometheus");
        assertThat(metrics).contains("http_server_requests_seconds_bucket{")
                .contains("status=\"401\"")
                .contains("le=\"0.005\"")
                .contains("le=\"0.25\"")
                .contains("le=\"10.0\"");
    }
}
