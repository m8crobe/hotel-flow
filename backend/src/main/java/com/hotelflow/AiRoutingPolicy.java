package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.Route.*;

import org.springframework.stereotype.Component;

import java.time.*;
import java.util.List;

@Component
class AiRoutingPolicy {
    enum ServerMode {
        PAID_FIRST,
        FREE_FIRST,
        PAID_ONLY
    }

    enum Mode {
        AUTO_PAID_FIRST,
        FREE_ONLY,
        FALLBACK_SIMULATION;

        @com.fasterxml.jackson.annotation.JsonCreator
        static Mode parse(String value) {
            return valueOf(value);
        }
    }

    enum Route {
        PAID,
        FREE,
        FALLBACK
    }

    record Preference(Mode mode, String model) {}

    record State(
            String period,
            long spent,
            long reserved,
            boolean paidLocked,
            boolean stopped,
            Instant paidUntil,
            Instant freeUntil,
            Instant now) {
        String month() {
            return YearMonth.from(now.atZone(ZoneOffset.UTC)).toString();
        }

        boolean locked(long limit) {
            return paidLocked || !month().equals(period) || spent + reserved >= limit;
        }
    }

    private final AiSettings settings;
    private final GeminiGateway gemini;

    private final GeminiCatalog catalog;

    AiRoutingPolicy(AiSettings settings, GeminiGateway gemini, GeminiCatalog catalog) {
        this.catalog = catalog;
        this.settings = settings;
        this.gemini = gemini;
    }

    List<AiSettings.Model> activeModels() {
        return catalog.current().models();
    }

    GeminiCatalog.Snapshot snapshot() {
        return catalog.current();
    }

    boolean selectable(String id, Route route) {
        return activeModels().stream().anyMatch(m -> m.route() == route && m.model().equals(id));
    }

    String modelId(Preference pref, Route route) {
        if (route == FALLBACK) return "rules";
        return route == FREE && pref.mode() != Mode.FREE_ONLY
                ? settings.defaultModel(FREE)
                : pref.model();
    }

    AiSettings.Price price(Preference pref, Route route) {
        String id = modelId(pref, route);
        return activeModels().stream()
                .filter(m -> m.route() == route && m.model().equals(id))
                .findFirst().map(settings::price).orElse(null);
    }

    Preference resolve(Preference saved) {
        // Retain selected dynamic IDs even if the current price or listing disappears.
        if (saved != null && saved.mode() != Mode.FREE_ONLY
                && GeminiGateway.chatModelId(saved.model())
                && !settings.allowed(saved.model(), FREE)) return saved;
        var p = settings.resolve(saved);
        // Keep an explicit choice even after retirement. Never silently upgrade a paid model.
        if (saved != null && p.model().equals(saved.model())) return p;
        Route route = p.mode() == Mode.FREE_ONLY ? FREE : PAID;
        if (route == PAID && settings.defaultPaidModel() != null) {
            var configured = settings.defaultPaidModel().strip().toLowerCase(java.util.Locale.ROOT);
            if (selectable(configured, PAID)) return new Preference(p.mode(), configured);
        }
        if (selectable(p.model(), route)) return p;
        return activeModels().stream().filter(m -> m.route() == route)
                .map(m -> new Preference(p.mode(), m.model())).findFirst().orElse(p);
    }

    List<Route> candidates(Mode mode) {
        if (mode == Mode.FALLBACK_SIMULATION) return List.of();
        if (mode == Mode.FREE_ONLY)
            return settings.routingMode() == ServerMode.PAID_ONLY ? List.of() : List.of(FREE);
        return switch (settings.routingMode()) {
            case PAID_FIRST -> List.of(PAID, FREE);
            case FREE_FIRST -> List.of(FREE, PAID);
            case PAID_ONLY -> List.of(PAID);
        };
    }

    String exclusion(State state, Preference pref, Route route) {
        if (state.stopped()) return "KILL_SWITCH";
        if (!candidates(pref.mode()).contains(route)) return "MODE";
        if (route == PAID && snapshot().overLimit().contains(pref.model())) return "MODEL_PRICE_LIMIT";
        if (route == PAID && state.locked(settings.limit())) return "BUDGET_LOCK";
        Instant until = route == PAID ? state.paidUntil() : state.freeUntil();
        if (until != null && until.isAfter(state.now())) return "COOLDOWN";
        if (!gemini.enabled(route) || price(pref, route) == null)
            return "UNAVAILABLE";
        return null;
    }
}
