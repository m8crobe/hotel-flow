package com.hotelflow;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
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
            "TRUSTED_PROXY_REGEX=^127\\.0\\.0\\.1$",
            "OPS_ADMIN_ENABLED=true",
            "OPS_ADMIN_ALLOWED_IPS=203.0.113.10/32",
            "OPS_ADMIN_KEY=prod-opt-in-admin-secret-key-9876543210"
        })
class ProdOpsAdminAllowlistIntegrationTest {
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
    @Autowired JdbcTemplate sql;
    final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @Test
    void explicitOpsAdminOptInEnforcesIpAllowlistBeforeKeyCheck() throws Exception {
        var deniedReq =
                HttpRequest.newBuilder(
                                URI.create("http://127.0.0.1:" + port + "/api/ops-admin/ai/status"))
                        .header("X-Ops-Admin-Key", "prod-opt-in-admin-secret-key-9876543210")
                        .header("X-Forwarded-For", "203.0.113.10, 203.0.113.99")
                        .GET()
                        .build();
        var deniedRes = http.send(deniedReq, HttpResponse.BodyHandlers.ofString());
        assertThat(deniedRes.statusCode()).isEqualTo(403);
        assertThat(
                        sql.queryForObject(
                                "SELECT count(*) FROM hotel.ai_security_audit_log WHERE"
                                    + " reason='ADMIN_IP_DENIED'",
                                Integer.class))
                .isEqualTo(1);

        var allowedReq =
                HttpRequest.newBuilder(
                                URI.create("http://127.0.0.1:" + port + "/api/ops-admin/ai/status"))
                        .header("X-Ops-Admin-Key", "prod-opt-in-admin-secret-key-9876543210")
                        .header("X-Forwarded-For", "198.51.100.5, 203.0.113.10")
                        .GET()
                        .build();
        var allowedRes = http.send(allowedReq, HttpResponse.BodyHandlers.ofString());
        assertThat(allowedRes.statusCode()).isEqualTo(200);
        assertThat(allowedRes.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(allowedRes.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }
}
