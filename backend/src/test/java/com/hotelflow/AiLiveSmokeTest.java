package com.hotelflow;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;

/** Explicit opt-in on an approved test project only. Never switch to a second project. */
@Tag("live-ai")
@EnabledIfEnvironmentVariable(named = "HOTEL_FLOW_LIVE_AI", matches = "PAID|FREE")
@EnabledIf("hasTestKey")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "hotel.simulation.auto=false", "hotel.simulation.guests=false", "hotel.seed-groups=0",
            "hotel.initial-time=2026-06-18T15:00:00", "AI_SESSION_LIMIT=1", "AI_DAILY_LIMIT=5",
            "AI_IP_DAILY_LIMIT=5", "AI_MAX_OUTPUT_TOKENS=1024", "AI_PAID_SWITCH_THRESHOLD_USD=0.10",
            "OPS_ADMIN_KEY="
        })
class AiLiveSmokeTest extends AiHttpTestSupport {
    static final String ROUTE = System.getenv("HOTEL_FLOW_LIVE_AI");

    static boolean hasTestKey() {
        String key = System.getenv("GEMINI_" + ROUTE + "_API_KEY");
        return key != null && !key.isBlank();
    }

    @DynamicPropertySource
    static void isolateProject(DynamicPropertyRegistry registry) {
        boolean paid = "PAID".equals(ROUTE);
        registry.add("AI_ROUTING_MODE", () -> paid ? "PAID_ONLY" : "FREE_FIRST");
    }

    @Override
    void checkPublic(String value, Hotel.Session session) {
        super.checkPublic(value, session);
        excludes(value, System.getenv("GEMINI_" + ROUTE + "_API_KEY"));
    }

    @org.springframework.beans.factory.annotation.Autowired AiSettings settings;

    @Test
    void approvedProjectReturnsGroundedReadAndSettlesUsage() throws Exception {
        var status =
                preference(
                        "PAID".equals(ROUTE) ? "AUTO_PAID_FIRST" : "FREE_ONLY",
                        settings.defaultModel(AiRoutingPolicy.Route.valueOf(ROUTE)),
                        200);
        assertThat(status.required("effectiveRoute").asText()).isEqualTo(ROUTE);
        var answer = ask(a, "내일 2인 객실 가용 현황을 확인해 주세요", true);
        System.out.printf(
                "Live ledgers spentMicros=%d reservedMicros=%d%n",
                ledger.state().spent(), ledger.state().reserved());
        assertThat(answer.at("/metadata/apiType").asText())
                .as("decision %s, audits %s", answer.at("/metadata/reason").asText(), audit())
                .isEqualTo(ROUTE);
        var metadata = answer.required("metadata");
        String model = status.required("effectiveModel").asText();
        assertThat(metadata.required("selectedModel").asText()).isEqualTo(model);
        assertThat(metadata.required("model").asText()).isEqualTo(model);
        assertThat(metadata.required("providerModel").asText()).startsWith("gemini-");
        System.out.printf(
                "Live route=%s requested=%s provider=%s estimatedUsd=%s%n",
                ROUTE,
                model,
                metadata.path("providerModel").asText(),
                metadata.path("estimatedUsd").decimalValue());
        assertThat(answer.at("/metadata/reason").asText()).isEqualTo("OK");
        assertThat(answer.at("/sources/0/tool").asText()).isEqualTo("getOperationsSummary");
        assertThat(answer.required("sources").findValuesAsText("tool"))
                .contains("getTomorrowCapacityCheck");
        assertThat(audit())
                .contains("TOOLS_REGISTERED", "TOOL_CALLED")
                .doesNotContain("AI_TOOL_REJECTED");
        assertThat(
                        count(
                                "SELECT count(*) FROM hotel.ai_security_audit_log WHERE"
                                        + " reason='TOOL_CALLED' AND"
                                        + " jsonb_exists(tool_names,'getTomorrowCapacityCheck')"))
                .isPositive();
        assertThat(
                        count(
                                "SELECT count(*) FROM hotel.ai_usage_log WHERE api_type<>? OR"
                                        + " state<>'SETTLED'",
                                ROUTE))
                .isZero();
        long spent = count("SELECT sum(cost_usd)*1000000 FROM hotel.ai_usage_log");
        assertThat(ledger.state().spent()).isEqualTo(spent).isBetween(0L, 100_000L);
        if ("FREE".equals(ROUTE)) assertThat(spent).isZero();
        else assertThat(spent).isPositive();
        assertThat(get(a, HISTORY, 200).size()).isOne();
    }
}
