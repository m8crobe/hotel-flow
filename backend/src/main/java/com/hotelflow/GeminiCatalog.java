package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.Route;
import static com.hotelflow.AiRoutingPolicy.Route.*;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

@Component
class GeminiCatalog {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(GeminiCatalog.class);
    private final GeminiGateway gateway;
    private final AiSettings settings;
    private final GeminiPricing pricing;
    private final boolean enabled;
    private final Clock clock;
    private volatile Snapshot snapshot;

    record Snapshot(
            List<AiSettings.Model> models,
            List<String> pending,
            Set<String> overLimit,
            Instant verifiedAt) {}

    // Keep provider I/O off both the simulation scheduler and database transactions.
    private final ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());

    @org.springframework.beans.factory.annotation.Autowired
    GeminiCatalog(GeminiGateway gateway, AiSettings settings, GeminiPricing pricing,
            @Value("${hotel-flow.ai.sync-models:false}") boolean enabled) {
        this(gateway, settings, pricing, enabled, Clock.systemUTC());
    }

    GeminiCatalog(GeminiGateway gateway, AiSettings settings, GeminiPricing pricing,
            boolean enabled, Clock clock) {
        this.gateway = gateway;
        this.settings = settings;
        this.pricing = pricing;
        this.enabled = enabled;
        this.clock = clock;
        var allowed = new ArrayList<AiSettings.Model>();
        var overLimit = new HashSet<String>();
        for (var model : settings.modelAllowlist()) {
            var rate = AiSettings.parsePrice(model);
            if (rate == null) continue;
            if (model.route() == PAID && settings.exceedsPaidCap(rate.input(), rate.output()))
                overLimit.add(model.model());
            else allowed.add(model);
        }
        var initial = new Snapshot(List.copyOf(allowed), List.of(), Set.copyOf(overLimit), null);
        snapshot = enabled ? suspendPaid(initial) : initial;
    }

    @PostConstruct
    void start() {
        if (enabled) worker.execute(this::run);
    }

    private void run() {
        boolean ok = false;
        try {
            ok = refresh();
        } finally {
            if (!worker.isShutdown()) worker.schedule(this::run, ok ? 24 : 1, TimeUnit.HOURS);
        }
    }

    @PreDestroy
    void close() {
        worker.shutdownNow();
    }

    private static Snapshot suspendPaid(Snapshot old) {
        var pending = new TreeSet<>(old.pending());
        old.models().stream().filter(m -> m.route() == PAID).forEach(m -> pending.add(m.model()));
        return new Snapshot(old.models().stream().filter(m -> m.route() == FREE).toList(),
                List.copyOf(pending), old.overLimit(), null);
    }

    Snapshot current() {
        var value = snapshot;
        if (value.verifiedAt() != null
                && !clock.instant().isBefore(value.verifiedAt().plus(Duration.ofHours(48))))
            return suspendPaid(value);
        return value;
    }

    private Set<String> listed(Route route) {
        try {
            var names = gateway.chatModels(route);
            if (!names.isEmpty()) return names;
        } catch (RuntimeException ignored) {
            // Provider errors can contain credentials.
        }
        LOG.warn("Gemini model sync failed for {}", route);
        return null;
    }

    boolean refresh() {
        var before = current();
        var models = new ArrayList<AiSettings.Model>();
        var pending = new TreeSet<String>();
        var overLimit = new HashSet<String>();
        boolean ok = true;
        Instant verifiedAt = before.verifiedAt();
        if (gateway.enabled(PAID)) {
            var names = listed(PAID);
            Map<String, GeminiPricing.Rates> prices = null;
            if (names != null) {
                try {
                    prices = pricing.fetch();
                } catch (IOException | RuntimeException failure) {
                    LOG.warn("Gemini pricing unavailable. Retrying in one hour.");
                }
            }
            if (prices == null) {
                // Never admit new IDs from a failed refresh or resurrect removed models.
                ok = false;
                overLimit.addAll(before.overLimit());
                if (names != null) overLimit.retainAll(names);
                if (names == null) pending.addAll(before.pending());
                else pending.addAll(names);
                before.models().stream().filter(m -> m.route() == PAID)
                        .filter(m -> names == null || names.contains(m.model())).forEach(models::add);
            } else {
                var ids = new LinkedHashSet<String>();
                settings.modelAllowlist().stream().filter(m -> m.route() == PAID)
                        .map(AiSettings.Model::model).filter(names::contains).forEach(ids::add);
                ids.addAll(new TreeSet<>(names));
                for (String id : ids) {
                    if (settings.allowed(id, FREE)) continue;
                    var rate = prices.get(id);
                    if (rate == null) {
                        pending.add(id);
                        continue;
                    }
                    if (settings.exceedsPaidCap(rate.input(), rate.output())) {
                        overLimit.add(id);
                        continue;
                    }
                    var base = settings.modelAllowlist().stream()
                            .filter(m -> m.model().equals(id)).findFirst().orElse(null);
                    var model = new AiSettings.Model(id, PAID, rate.level(),
                            rate.input().toPlainString(), rate.output().toPlainString(),
                            base == null ? null : base.thinkingLevel());
                    if (settings.price(model) != null) models.add(model);
                    else pending.add(id);
                }
                verifiedAt = models.isEmpty() && overLimit.isEmpty() ? null : clock.instant();
                if (verifiedAt == null) {
                    ok = false;
                    LOG.warn("No Gemini Standard prices matched. Paid calls suspended.");
                }
            }
        }
        if (gateway.enabled(FREE)) {
            var names = listed(FREE);
            if (names == null) ok = false;
            var candidates = names == null ? before.models() : settings.modelAllowlist();
            candidates.stream().filter(m -> m.route() == FREE)
                    .filter(m -> names == null || names.contains(m.model())).forEach(models::add);
        }
        pending.removeAll(overLimit);
        pending.removeIf(id -> settings.allowed(id, FREE));
        models.forEach(m -> pending.remove(m.model()));
        var next = new Snapshot(List.copyOf(models), List.copyOf(pending),
                Set.copyOf(overLimit), verifiedAt);
        if (!before.models().equals(next.models()))
            LOG.info("Gemini catalog updated. Active: {}, pending: {}", models.size(), pending.size());
        snapshot = next;
        return ok;
    }
}
