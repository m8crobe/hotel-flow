package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.*;
import static com.hotelflow.AiRoutingPolicy.Route.*;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.*;
import com.google.genai.types.HttpOptions;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

@SpringBootTest(
        properties = {
            "hotel.simulation.auto=false",
            "hotel.seed-groups=0",
            "GEMINI_PAID_API_KEY=",
            "GEMINI_FREE_API_KEY=",
            "GEMINI_PAID_MODEL=test-paid",
            "GEMINI_FREE_MODEL=test-free",
            "GEMINI_PAID_INPUT_USD_PER_MILLION_TOKENS=1",
            "GEMINI_PAID_OUTPUT_USD_PER_MILLION_TOKENS=2",
            "GEMINI_FREE_INPUT_USD_PER_MILLION_TOKENS=0",
            "GEMINI_FREE_OUTPUT_USD_PER_MILLION_TOKENS=0",
            "AI_PAID_SWITCH_THRESHOLD_USD=8.00",
            "AI_ROUTING_MODE=PAID_FIRST",
            "AI_MAX_OUTPUT_TOKENS=1024",
            "AI_SESSION_LIMIT=20",
            "AI_IP_DAILY_LIMIT=100",
            "AI_DAILY_LIMIT=1000"
        })
@AutoConfigureMockMvc
@Testcontainers
class AiIntegrationTests {
    @Container
    static final PostgreSQLContainer<?> db =
            new PostgreSQLContainer<>("postgres:17-alpine")
                    .withPassword(UUID.randomUUID().toString());

    static final String admin = UUID.randomUUID().toString();
    static final Queue<String> responses = new ConcurrentLinkedQueue<>();
    static final List<String> sent = new CopyOnWriteArrayList<>();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", db::getJdbcUrl);
        registry.add("spring.datasource.username", db::getUsername);
        registry.add("spring.datasource.password", db::getPassword);
        registry.add("OPS_ADMIN_KEY", () -> admin);
    }

    @TestConfiguration
    static class Stub {
        @Bean(destroyMethod = "stopServer")
        LocalServer mockServer() throws IOException {
            return new LocalServer();
        }

        @Bean
        @Primary
        GeminiGateway testGateway(AiSettings settings, LocalServer mock) {
            return new GeminiGateway(
                    settings,
                    UUID.randomUUID().toString(),
                    UUID.randomUUID().toString(),
                    HttpOptions.builder()
                            .baseUrl("http://127.0.0.1:" + mock.server.getAddress().getPort()));
        }
    }

    static class LocalServer {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

        LocalServer() throws IOException {
            server.createContext(
                    "/",
                    exchange -> {
                        sent.add(
                                exchange.getRequestURI().getPath()
                                        + " "
                                        + new String(
                                                exchange.getRequestBody().readAllBytes(),
                                                StandardCharsets.UTF_8));
                        String response = responses.poll();
                        boolean error = response == null || response.equals("429");
                        if (error)
                            response =
                                    "{\"error\":{\"code\":429,\"message\":\"quota\",\"status\":\"RESOURCE_EXHAUSTED\"}}";
                        byte[] body = response.getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().set("Content-Type", "application/json");
                        exchange.sendResponseHeaders(error ? 429 : 200, body.length);
                        exchange.getResponseBody().write(body);
                        exchange.close();
                    });
            server.start();
        }

        public void stopServer() {
            server.stop(0);
        }
    }

    @Autowired SandboxService sessions;
    @Autowired AiBudgetGuardService guard;
    @Autowired AiBudgetMapper ledger;
    @Autowired AiMapper ai;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate sql;
    @Autowired ObjectMapper json;
    @Autowired AiSettings settings;
    Hotel.Session session;
    String s;
    final Preference pref = new Preference(Mode.AUTO_PAID_FIRST, "standard");

    @BeforeEach
    void init() {
        sql.execute("TRUNCATE hotel.ai_request,hotel.ops_admin_attempt CASCADE");
        sql.update("DELETE FROM hotel.ai_budget_state");
        sql.update("INSERT INTO hotel.ai_budget_state DEFAULT VALUES");
        session = sessions.create(new Hotel.CreateSandbox(null, 12L));
        s = session.sandbox().sandboxId();
        sent.clear();
        responses.clear();
    }

    @Test
    void onlyOneConcurrentHoldAndSingleSettlement() throws Exception {
        long estimate = settings.price("standard", PAID).reserve(10000, 1024);
        long spent = settings.limit() - estimate;
        sql.update("UPDATE hotel.ai_budget_state SET spent=?", spent);
        String b = sessions.create(new Hotel.CreateSandbox(null, 12L)).sandbox().sandboxId();
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var results =
                    List.of(s, b).stream()
                            .map(
                                    id ->
                                            pool.submit(
                                                    () -> {
                                                        String request =
                                                                guard.admit(
                                                                                id,
                                                                                "hash",
                                                                                "key",
                                                                                "fingerprint")
                                                                        .request();
                                                        gate.await(5, TimeUnit.SECONDS);
                                                        return guard.reserve(
                                                                        id, request, pref, PAID,
                                                                        10000)
                                                                .ticket();
                                                    }))
                            .toList();
            List<AiBudgetGuardService.Ticket> wins = new ArrayList<>();
            for (var result : results) {
                var t = result.get(10, TimeUnit.SECONDS);
                if (t != null) wins.add(t);
            }
            assertThat(wins).hasSize(1);
            var t = wins.getFirst();
            assertThat(ledger.state().reserved()).isEqualTo(estimate);
            assertThat(guard.dispatch(t, ai.active(s, t.request()) ? s : b, pref)).isTrue();
            guard.settle(t, 100, 15, 50, "OK");
            guard.settle(t, 100, 15, 50, "OK");
            assertThat(ledger.state().reserved()).isZero();
            assertThat(ledger.state().spent()).isEqualTo(spent + 130);
        }
    }

    @Test
    void adminLockoutStopAndMonthlyConfirmation() throws Exception {
        String path = "/api/ops-admin/ai/";
        for (int i = 0; i < 5; i++)
            mvc.perform(post(path + "stop").header("X-Ops-Admin-Key", "invalid"))
                    .andExpect(status().isForbidden());
        mvc.perform(post(path + "stop").header("X-Ops-Admin-Key", admin))
                .andExpect(status().isTooManyRequests());
        sql.update("UPDATE hotel.ops_admin_attempt SET blocked_until=now()-interval '1 second'");
        mvc.perform(post(path + "stop").header("X-Ops-Admin-Key", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stopped").value(true));
        sql.update("UPDATE hotel.ai_budget_state SET period='2000-01',spent=321");
        mvc.perform(post(path + "resume").header("X-Ops-Admin-Key", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paidLocked").value(true));
        assertThat(ledger.state().spent()).isEqualTo(321);
        String credits =
                json.writeValueAsString(
                        Map.of(
                                "period",
                                ledger.state().month(),
                                "creditsConfirmed",
                                true,
                                "reconciled",
                                true));
        mvc.perform(
                        post(path + "credits")
                                .header("X-Ops-Admin-Key", admin)
                                .contentType("application/json")
                                .content(credits))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paidLocked").value(false));
        mvc.perform(
                        post(path + "credits")
                                .header("X-Ops-Admin-Key", admin)
                                .contentType("application/json")
                                .content(credits))
                .andExpect(status().isConflict());
    }
}
