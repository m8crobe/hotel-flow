package com.hotelflow;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

@Testcontainers
@DirtiesContext
@ActiveProfiles("prod")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "hotel.simulation.auto=false",
            "hotel.simulation.guests=false",
            "hotel-flow.ai.sync-models=false",
            "FRONTEND_ORIGINS=https://hotel.example.org",
            "TRUSTED_PROXY_REGEX=^127\\.0\\.0\\.1$",
            "SANDBOX_STARTS_PER_MINUTE=2",
            "OPS_ADMIN_KEY=prod-test-admin-secret-key-0123456789"
        })
class ProdSecurityIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> db =
            new PostgreSQLContainer<>("postgres:17-alpine")
                    .withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", db::getJdbcUrl);
        registry.add("spring.datasource.username", db::getUsername);
        registry.add("spring.datasource.password", db::getPassword);
    }

    @LocalServerPort int port;
    final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private HttpResponse<String> send(
            String method, String path, String body, String... headers) throws Exception {
        var builder =
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                        .method(
                                method,
                                body == null
                                        ? HttpRequest.BodyPublishers.noBody()
                                        : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) builder.header("Content-Type", "application/json");
        for (int i = 0; i < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void prodProfileClosesOpsAdminSwaggerAndExtraActuatorWithoutCaddyAndSetsSecurityHeaders()
            throws Exception {
        // Without Caddy, /api/ops-admin/** must return 404 by default in prod even with a valid key.
        var opsGet =
                send(
                        "GET",
                        "/api/ops-admin/ai/status",
                        null,
                        "X-Ops-Admin-Key",
                        "prod-test-admin-secret-key-0123456789");
        assertThat(opsGet.statusCode()).isEqualTo(404);
        assertThat(opsGet.headers().firstValue("Cache-Control")).hasValue("no-store");

        var opsPost =
                send(
                        "POST",
                        "/api/ops-admin/ai/stop",
                        "{}",
                        "X-Ops-Admin-Key",
                        "prod-test-admin-secret-key-0123456789");
        assertThat(opsPost.statusCode()).isEqualTo(404);

        // Swagger/OpenAPI and non-health Actuator paths must be blocked at Spring Security layer.
        assertThat(send("GET", "/v3/api-docs", null).statusCode()).isEqualTo(403);
        assertThat(send("GET", "/swagger-ui/index.html", null).statusCode()).isEqualTo(403);
        assertThat(send("GET", "/swagger-ui.html", null).statusCode()).isEqualTo(403);
        assertThat(send("GET", "/actuator/env", null).statusCode()).isEqualTo(403);

        // Health endpoints remain minimal and carry hardened headers directly from Spring Boot.
        var actuatorHealth =
                send(
                        "GET",
                        "/actuator/health",
                        null,
                        "X-Forwarded-For",
                        "203.0.113.10",
                        "X-Forwarded-Proto",
                        "https");
        assertThat(actuatorHealth.statusCode()).isEqualTo(200);
        assertThat(actuatorHealth.body()).isEqualTo("{\"status\":\"UP\"}");
        assertThat(actuatorHealth.headers().firstValue("X-Content-Type-Options"))
                .hasValue("nosniff");
        assertThat(actuatorHealth.headers().firstValue("X-Frame-Options")).hasValue("DENY");
        assertThat(actuatorHealth.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");
        assertThat(actuatorHealth.headers().firstValue("Permissions-Policy"))
                .hasValue("camera=(), microphone=(), geolocation=()");
        assertThat(actuatorHealth.headers().firstValue("Content-Security-Policy")).isPresent();
        assertThat(actuatorHealth.headers().firstValue("Strict-Transport-Security")).isPresent();

        var apiHealth = send("GET", "/api/health", null);
        assertThat(apiHealth.statusCode()).isEqualTo(200);
        assertThat(apiHealth.body()).isEqualTo("{\"status\":\"UP\"}");
    }

    @Test
    void trustedProxyResolvesRealClientIpAndBlocksSpoofedForwardedPrefixOnRateLimit()
            throws Exception {
        // RemoteIpValve trusts 127.0.0.1 and peels the rightmost non-internal XFF entry (203.0.113.77),
        // ignoring client-spoofed left entries (1.2.3.4, 5.6.7.8, 9.9.9.9).
        var first =
                send(
                        "POST",
                        "/api/sandboxes",
                        "{\"seed\":101}",
                        "X-Forwarded-For",
                        "1.2.3.4, 203.0.113.77");
        var second =
                send(
                        "POST",
                        "/api/sandboxes",
                        "{\"seed\":102}",
                        "X-Forwarded-For",
                        "5.6.7.8, 203.0.113.77");
        var blocked =
                send(
                        "POST",
                        "/api/sandboxes",
                        "{\"seed\":103}",
                        "X-Forwarded-For",
                        "9.9.9.9, 203.0.113.77");

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(blocked.statusCode()).isEqualTo(429);
        assertThat(blocked.headers().firstValue("Retry-After")).hasValue("60");

        // A distinct client IP behind the same trusted proxy still has its own independent quota.
        var otherClient =
                send(
                        "POST",
                        "/api/sandboxes",
                        "{\"seed\":104}",
                        "X-Forwarded-For",
                        "203.0.113.78");
        assertThat(otherClient.statusCode()).isEqualTo(200);
    }
}
