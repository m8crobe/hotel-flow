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
import java.util.List;

class AiRoutingPolicyTests {
    @Test
    void deployedDefaultsCannotChangeTheAllowlistOrItsPrices() throws Exception {
        var env =
                new MockEnvironment()
                        .withProperty("GEMINI_PAID_MODEL", "gemini-4-neon")
                        .withProperty("GEMINI_FREE_MODEL", "unlisted")
                        .withProperty("HF_PAID_INPUT_USD_PER_MILLION_TOKENS", "99");
        for (var source :
                new YamlPropertySourceLoader()
                        .load("app", new ClassPathResource("application.yml")))
            env.getPropertySources().addLast(source);
        var settings = Binder.get(env).bind("hotel-flow.ai", AiSettings.class).get();
        assertThat(settings.modelAllowlist()).hasSize(5);
        assertThat(settings.maxPaidInputUsdPerMillionTokens()).isEqualByComparingTo("3.00");
        assertThat(settings.maxPaidOutputUsdPerMillionTokens()).isEqualByComparingTo("15.00");
        var hydrogen =
                settings.modelAllowlist().stream()
                        .filter(m -> m.model().equals("gemini-4-hydrogen"))
                        .findFirst()
                        .orElseThrow();
        assertThat(hydrogen.thinkingLevel().name()).isEqualTo("LOW");
        assertThat(settings.maxOutputTokens()).isEqualTo(1024);
        var price = settings.price(hydrogen.model(), PAID);
        assertThat(price.reserve(0, 1024)).isEqualTo(9216);
        assertThat(price.reserve(0, 4096)).isEqualTo(36864);
        assertThat(settings.defaultModel(PAID)).isEqualTo("gemini-4-neon");
        assertThat(settings.defaultModel(FREE)).isEqualTo("gemini-3.5-flash-lite");
        assertThat(settings.resolve(new Preference(AUTO_PAID_FIRST, "standard")).model())
                .isEqualTo("gemini-4-neon");
        assertThat(settings.price("unlisted", PAID)).isNull();
        assertThat(settings.price("gemini-3.8-flash", PAID).cost(100, 10)).isEqualTo(225);
        assertThat(settings.price("gemini-4-hydrogen", PAID).cost(100, 10)).isEqualTo(225);
        assertThat(settings.price("gemini-3.1-pro-preview", PAID).cost(100, 10)).isEqualTo(320);
        assertThat(settings.price("gemini-4-neon", PAID).cost(1246, 941)).isEqualTo(17853);
        assertThat(settings.price("gemini-4-neon", PAID).reserve(100, 10)).isEqualTo(540);
        assertThat(settings.price("gemini-4-neon", FREE).cost(100, 10)).isZero();
        assertThat(settings.price("gemini-3.5-flash-lite", PAID)).isNull();
    }

    private AiSettings config(
            ServerMode mode, String paidPrice, String freePrice, String threshold) {
        return new AiSettings(
                mode,
                threshold,
                BigDecimal.valueOf(3),
                BigDecimal.valueOf(15),
                AUTO_PAID_FIRST,
                BigDecimal.ONE,
                20,
                100,
                1000,
                1024,
                "paid-test",
                "free-test",
                List.of(
                        new AiSettings.Model("paid-test", PAID, "보통", paidPrice, "1.5", null),
                        new AiSettings.Model("free-test", FREE, "무료", freePrice, "0", null)));
    }

    @Test
    void personalModeCannotEscalateOperatorPolicy() {
        for (var mode : ServerMode.values()) {
            var policy = new AiRoutingPolicy(config(mode, "1", "0", "8"), null, null);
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
            assertThat(settings.price("paid-test", PAID)).isNull();
            assertThat(settings.price("free-test", FREE)).isNull();
            assertThat(settings.limit()).isZero();
        }
        var settings = config(ServerMode.PAID_FIRST, "0.0000001", "0", "8.0000009");
        assertThat(settings.price("other", PAID)).isNull();
        assertThat(settings.price("paid-test", PAID).cost(1, 1)).isEqualTo(3);
        assertThat(settings.price("paid-test", PAID).reserve(1, 1)).isEqualTo(4);
        assertThat(settings.limit()).isEqualTo(8000000);
    }

    @Test
    void modeChangeUsesMatchingProjectOnly() {
        var settings = config(ServerMode.PAID_FIRST, "1", "0", "8");
        assertThat(settings.resolve(new Preference(FREE_ONLY, "paid-test")).model())
                .isEqualTo("free-test");
        assertThat(settings.resolve(new Preference(AUTO_PAID_FIRST, "free-test")).model())
                .isEqualTo("paid-test");
    }
}
