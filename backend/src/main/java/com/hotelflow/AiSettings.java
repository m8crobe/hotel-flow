package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.*;

import org.springframework.ai.google.genai.common.GoogleGenAiThinkingLevel;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.*;
import java.util.List;

@ConfigurationProperties("hotel-flow.ai")
record AiSettings(
        ServerMode routingMode,
        String paidSwitchThresholdUsd,
        BigDecimal maxPaidInputUsdPerMillionTokens,
        BigDecimal maxPaidOutputUsdPerMillionTokens,
        Mode defaultUserMode,
        BigDecimal krwPerUsd,
        int sessionLimit,
        int ipDailyLimit,
        int dailyLimit,
        int maxOutputTokens,
        String defaultPaidModel,
        String defaultFreeModel,
        List<Model> modelAllowlist) {
    AiSettings {
        if (maxPaidInputUsdPerMillionTokens == null
                || maxPaidOutputUsdPerMillionTokens == null
                || maxPaidInputUsdPerMillionTokens.signum() <= 0
                || maxPaidOutputUsdPerMillionTokens.signum() <= 0
                || krwPerUsd.signum() <= 0
                || maxOutputTokens < 1
                || maxOutputTokens > 8192
                || modelAllowlist.isEmpty()
                || modelAllowlist.stream().map(Model::model).distinct().count()
                        != modelAllowlist.size()
                || modelAllowlist.stream().noneMatch(m -> m.route() == Route.PAID)
                || modelAllowlist.stream().noneMatch(m -> m.route() == Route.FREE))
            throw new IllegalArgumentException("Invalid AI limits or models");
        modelAllowlist = List.copyOf(modelAllowlist);
    }

    record Model(
            String model,
            Route route,
            String costLevel,
            String inputUsdPerMillionTokens,
            String outputUsdPerMillionTokens,
            GoogleGenAiThinkingLevel thinkingLevel) {
        Model {
            if (model == null
                    || !model.matches("[A-Za-z0-9._-]{1,100}")
                    || route == null
                    || route == Route.FALLBACK
                    || costLevel == null
                    || costLevel.isBlank()) throw new IllegalArgumentException("Invalid AI model");
        }
    }

    boolean allowed(String id, Route route) {
        return modelAllowlist.stream().anyMatch(m -> m.model().equals(id) && m.route() == route);
    }

    String defaultModel(Route route) {
        String configured = route == Route.PAID ? defaultPaidModel : defaultFreeModel;
        if (configured != null) {
            String id = configured.strip().toLowerCase(java.util.Locale.ROOT).replace(' ', '-');
            if (allowed(id, route)) return id;
        }
        return modelAllowlist.stream()
                .filter(m -> m.route() == route)
                .findFirst()
                .orElseThrow()
                .model();
    }

    // Old sessions stored a routing alias. Resolve it without discarding chat history.
    Preference resolve(Preference saved) {
        Mode mode = saved == null ? defaultUserMode : saved.mode();
        Route route = mode == Mode.FREE_ONLY ? Route.FREE : Route.PAID;
        String id = saved == null ? null : saved.model();
        return new Preference(mode, allowed(id, route) ? id : defaultModel(route));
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

    Price price(String id, Route route) {
        if (route == Route.FALLBACK) return new Price("rules", BigDecimal.ZERO, BigDecimal.ZERO);
        if (route == Route.FREE && allowed(id, Route.PAID))
            return price(defaultModel(Route.FREE), route);
        Model m =
                modelAllowlist.stream()
                        .filter(row -> row.route() == route && row.model().equals(id))
                        .findFirst()
                        .orElse(null);
        return price(m);
    }

    boolean exceedsPaidCap(BigDecimal input, BigDecimal output) {
        return input.compareTo(maxPaidInputUsdPerMillionTokens) > 0
                || output.compareTo(maxPaidOutputUsdPerMillionTokens) > 0;
    }

    Price price(Model m) {
        var rate = parsePrice(m);
        if (rate != null && m.route() == Route.PAID && exceedsPaidCap(rate.input(), rate.output()))
            return null;
        return rate;
    }

    static Price parsePrice(Model m) {
        if (m == null) return null;
        try {
            var input = decimal(m.inputUsdPerMillionTokens()).setScale(6, RoundingMode.UP);
            var output = decimal(m.outputUsdPerMillionTokens()).setScale(6, RoundingMode.UP);
            int expected = m.route() == Route.PAID ? 1 : 0;
            if (input.signum() != expected || output.signum() != expected) return null;
            return new Price(m.model(), input, output);
        } catch (NumberFormatException invalid) {
            return null;
        }
    }
}
