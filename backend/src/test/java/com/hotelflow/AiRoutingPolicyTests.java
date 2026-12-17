package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.*;
import static com.hotelflow.AiRoutingPolicy.Mode.*;
import static com.hotelflow.AiRoutingPolicy.Route.*;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import java.math.BigDecimal;
import java.util.Map;

class AiRoutingPolicyTests {
    @Test
    void deployedRatesOverrideLegacyVariablesInApplicationYaml() throws Exception {
        var env =
                new MockEnvironment()
                        .withProperty("GEMINI_PAID_MODEL", "test-paid")
                        .withProperty("GEMINI_PAID_INPUT_USD_PER_MILLION_TOKENS", "3")
                        .withProperty("GEMINI_PAID_OUTPUT_USD_PER_MILLION_TOKENS", "15");
        for (var source :
                new YamlPropertySourceLoader()
                        .load("app", new ClassPathResource("application.yml")))
            env.getPropertySources().addLast(source);
        var legacy =
                Binder.get(env)
                        .bind("hotel-flow.ai", AiSettings.class)
                        .get()
                        .price("standard", PAID);
        assertThat(legacy.cost(1246, 941)).isEqualTo(17853);
        env.setProperty("HF_PAID_INPUT_USD_PER_MILLION_TOKENS", "1.5");
        env.setProperty("HF_PAID_OUTPUT_USD_PER_MILLION_TOKENS", "5");
        var deployed =
                Binder.get(env)
                        .bind("hotel-flow.ai", AiSettings.class)
                        .get()
                        .price("standard", PAID);
        assertThat(deployed.cost(1246, 941)).isEqualTo(6574);
        assertThat(deployed.reserve(1246, 941)).isEqualTo(7889);
    }

    private AiSettings config(
            ServerMode mode, String paidPrice, String freePrice, String threshold) {
        var models =
                new AiSettings.Models(
                        new AiSettings.Model("paid-test", paidPrice, "1.5"),
                        new AiSettings.Model("free-test", freePrice, "0"));
        return new AiSettings(
                mode,
                threshold,
                AUTO_PAID_FIRST,
                BigDecimal.ONE,
                20,
                100,
                1000,
                1024,
                Map.of("standard", models));
    }

    @Test
    void personalModeCannotEscalateOperatorPolicy() {
        for (var mode : ServerMode.values()) {
            var policy = new AiRoutingPolicy(config(mode, "1", "0", "8"), null);
            assertThat(policy.candidates(FALLBACK_SIMULATION)).isEmpty();
            if (mode == ServerMode.PAID_ONLY) {
                assertThat(policy.candidates(FREE_ONLY)).isEmpty();
                assertThat(policy.candidates(AUTO_PAID_FIRST)).containsExactly(PAID);
            } else {
                assertThat(policy.candidates(FREE_ONLY)).containsExactly(FREE);
                if (mode == ServerMode.FREE_FIRST)
                    assertThat(policy.candidates(AUTO_PAID_FIRST)).containsExactly(FREE, PAID);
                else assertThat(policy.candidates(AUTO_PAID_FIRST)).containsExactly(PAID, FREE);
            }
        }
    }

    @Test
    void invalidConfigurationFailsClosedAndPricesRoundConservatively() {
        for (String invalid : new String[] {"", "-1", "NaN", "0", "1e9", null}) {
            var settings = config(ServerMode.PAID_FIRST, invalid, "0.1", invalid);
            assertThat(settings.price("standard", PAID)).isNull();
            assertThat(settings.price("standard", FREE)).isNull();
            assertThat(settings.limit()).isZero();
        }
        var settings = config(ServerMode.PAID_FIRST, "0.0000001", "0", "8.0000009");
        assertThat(settings.price("other", PAID)).isNull();
        assertThat(settings.price("standard", PAID).cost(1, 1)).isEqualTo(3);
        assertThat(settings.price("standard", PAID).reserve(1, 1)).isEqualTo(4);
        assertThat(settings.limit()).isEqualTo(8000000);
    }

    @Test
    void displayNamesInServerConfigResolveToCanonicalModelIds() {
        assertThat(new AiSettings.Model("Gemini 3.5 Flash-Lite", "0", "0").model())
                .isEqualTo("gemini-3.5-flash-lite");
        assertThat(new AiSettings.Model("test-model", "0", "0").model()).isEqualTo("test-model");
    }
}
