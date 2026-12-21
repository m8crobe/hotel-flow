package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.Route;
import static com.hotelflow.AiRoutingPolicy.Route.*;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.*;

@Component
class GeminiCatalog {
    private final GeminiGateway gateway;
    private final AiSettings settings;
    private final boolean enabled;
    private final Map<Route, Set<String>> available = new ConcurrentHashMap<>();
    // Do not block the simulation scheduler on provider I/O.
    private final ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());

    GeminiCatalog(GeminiGateway gateway, AiSettings settings,
            @Value("${hotel-flow.ai.sync-models:false}") boolean enabled) {
        this.gateway = gateway;
        this.settings = settings;
        this.enabled = enabled;
    }

    @PostConstruct
    void start() {
        if (enabled) worker.scheduleWithFixedDelay(this::refresh, 0, 24, TimeUnit.HOURS);
    }

    @PreDestroy
    void close() {
        worker.shutdownNow();
    }

    void refresh() {
        for (Route route : List.of(PAID, FREE)) {
            if (!gateway.enabled(route)) continue;
            try {
                Set<String> names = gateway.chatModels(route);
                if (names.isEmpty()) throw new IllegalStateException();
                available.put(route, Set.copyOf(names));
            } catch (RuntimeException failure) {
                LoggerFactory.getLogger(GeminiCatalog.class)
                        .warn("Gemini model sync failed for {}. Keeping previous list.", route);
            }
        }
    }

    boolean supports(Route route, String id) {
        var names = available.get(route);
        return names == null || names.contains(id);
    }

    List<AiSettings.Model> active() {
        return settings.modelAllowlist().stream()
                .filter(m -> supports(m.route(), m.model()))
                .toList();
    }

    List<String> pending() {
        // A provider listing proves neither pricing nor free-tier eligibility.
        return available.getOrDefault(PAID, Set.of()).stream()
                .filter(id -> !settings.allowed(id, PAID) && !settings.allowed(id, FREE))
                .sorted().toList();
    }
}
