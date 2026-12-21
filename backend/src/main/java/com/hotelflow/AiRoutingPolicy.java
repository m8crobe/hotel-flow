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
        return catalog.active();
    }

    List<String> pendingModels() {
        return catalog.pending();
    }

    boolean selectable(String id, Route route) {
        return settings.allowed(id, route) && catalog.supports(route, id);
    }

    Preference resolve(Preference saved) {
        var p = settings.resolve(saved);
        // Keep an explicit choice even after retirement. Never silently upgrade a paid model.
        if (saved != null && p.model().equals(saved.model())) return p;
        Route route = p.mode() == Mode.FREE_ONLY ? FREE : PAID;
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
        if (route == PAID && state.locked(settings.limit())) return "BUDGET_LOCK";
        Instant until = route == PAID ? state.paidUntil() : state.freeUntil();
        if (until != null && until.isAfter(state.now())) return "COOLDOWN";
        var price = settings.price(pref.model(), route);
        if (!gemini.enabled(route) || price == null || !catalog.supports(route, price.model()))
            return "UNAVAILABLE";
        return null;
    }
}
