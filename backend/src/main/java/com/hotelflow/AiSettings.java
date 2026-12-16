package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.*;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.*;
import java.util.Map;

@ConfigurationProperties("hotel-flow.ai")
record AiSettings(
        ServerMode routingMode,
        String paidSwitchThresholdUsd,
        Mode defaultUserMode,
        BigDecimal krwPerUsd,
        int sessionLimit,
        int ipDailyLimit,
        int dailyLimit,
        int maxOutputTokens,
        Map<String, Models> modelAllowlist) {
    AiSettings {
        if (krwPerUsd.signum() <= 0
                || maxOutputTokens < 1
                || maxOutputTokens > 8192
                || !modelAllowlist.containsKey("standard")
                || modelAllowlist.keySet().stream()
                        .anyMatch(k -> !k.matches("[a-z][a-z0-9-]{0,39}")))
            throw new IllegalArgumentException("Invalid AI limits or aliases");
    }

    record Models(Model paid, Model free) {}

    record Model(String model, String inputUsdPerMillionTokens, String outputUsdPerMillionTokens) {
        // Normalize a display name from server configuration, never a user-supplied alias.
        Model {
            if (model != null && model.matches("(?i)gemini [0-9]+(?:\\.[0-9]+)? [a-z][a-z0-9-]*"))
                model = model.toLowerCase(java.util.Locale.ROOT).replace(' ', '-');
        }
    }

    record Price(String model, BigDecimal input, BigDecimal output) {
        // A USD price per million tokens is numerically the micro-USD rate per token.
        long cost(int in, int out) {
            return input.multiply(BigDecimal.valueOf(in))
                    .setScale(0, RoundingMode.UP)
                    .add(output.multiply(BigDecimal.valueOf(out)).setScale(0, RoundingMode.UP))
                    .longValueExact();
        }

        long reserve(int in, int out) {
            return BigDecimal.valueOf(cost(in, out))
                    .multiply(new BigDecimal("1.2"))
                    .setScale(0, RoundingMode.UP)
                    .longValueExact();
        }
    }

    private static BigDecimal decimal(String raw) {
        if (raw == null || !raw.matches("[0-9]{1,6}(\\.[0-9]{1,12})?"))
            throw new NumberFormatException();
        return new BigDecimal(raw);
    }

    long limit() {
        try {
            return decimal(paidSwitchThresholdUsd)
                    .movePointRight(6)
                    .setScale(0, RoundingMode.DOWN)
                    .longValueExact();
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    Price price(String alias, Route route) {
        if (route == Route.FALLBACK) return new Price("rules", BigDecimal.ZERO, BigDecimal.ZERO);
        Models models = modelAllowlist.get(alias);
        if (models == null) return null;
        Model m = route == Route.PAID ? models.paid() : models.free();
        if (m == null || m.model() == null || !m.model().matches("[A-Za-z0-9._-]{1,100}"))
            return null;
        try {
            var input = decimal(m.inputUsdPerMillionTokens()).setScale(6, RoundingMode.UP);
            var output = decimal(m.outputUsdPerMillionTokens()).setScale(6, RoundingMode.UP);
            int expected = route == Route.PAID ? 1 : 0;
            if (input.signum() != expected || output.signum() != expected) return null;
            return new Price(m.model(), input, output);
        } catch (NumberFormatException invalid) {
            return null;
        }
    }
}
