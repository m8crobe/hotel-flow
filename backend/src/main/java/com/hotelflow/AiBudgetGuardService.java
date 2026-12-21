package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.*;
import static com.hotelflow.AiRoutingPolicy.Route.*;
import static com.hotelflow.Problem.*;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

@Service
class AiBudgetGuardService {
    record Ticket(
            String id,
            String request,
            String period,
            Route route,
            String alias,
            AiSettings.Price price,
            long estimate) {}

    record Attempt(Ticket ticket, String reason) {}

    record Admission(String request, AiMapper.Request previous) {}

    private final AiBudgetMapper ledger;
    private final AiMapper ai;
    private final AiSettings settings;
    private final AiRoutingPolicy policy;

    AiBudgetGuardService(
            AiBudgetMapper ledger, AiMapper ai, AiSettings settings, AiRoutingPolicy policy) {
        this.ledger = ledger;
        this.ai = ai;
        this.settings = settings;
        this.policy = policy;
    }

    private boolean limited(AiMapper.Counts counts) {
        return counts.total() >= settings.dailyLimit() || counts.byIp() >= settings.ipDailyLimit();
    }

    @Transactional
    Admission admit(String s, String ip, String key, String fingerprint) {
        return admit(s, ip, key, fingerprint, false);
    }

    @Transactional
    Admission admit(String s, String ip, String key, String fingerprint, boolean local) {
        ledger.lock();
        var previous = ai.existing(s, key);
        if (previous != null) {
            check(previous.fingerprint().equals(fingerprint), "KEY_REUSED");
            check(previous.response() != null, "AI_PENDING");
            return new Admission(previous.id(), previous);
        }
        if (local) {
            if (ai.localBurst(ip) >= 60) throw new Problem(429, "AI_BURST_LIMIT");
        } else if (ai.sessionCount(s) >= settings.sessionLimit() || limited(ai.requests(ip)))
            throw new Problem(429, "AI_RATE_LIMIT");
        String request = UUID.randomUUID().toString();
        ai.start(request, s, key, fingerprint, ip, local);
        return new Admission(request, null);
    }

    // Transactions end at the proxy boundary. No network I/O under a row lock.
    @Transactional
    Attempt reserve(String s, String request, Preference pref, Route route, int inputBound) {
        var state = ledger.lock();
        String reason = policy.exclusion(state, pref, route);
        if (reason == null && !ai.active(s, request)) reason = "SESSION_ENDED";
        if (reason == null && limited(ai.calls(request))) reason = "DAILY_LIMIT";
        if (reason != null) return skip(request, route, reason);
        var price = policy.price(pref, route);
        if (price == null) return skip(request, route, "UNAVAILABLE");
        long estimate = price.reserve(inputBound, settings.maxOutputTokens());
        if (route == PAID && estimate > settings.limit() - state.spent() - state.reserved())
            return skip(request, route, "BUDGET_INSUFFICIENT");
        Ticket t = ticket(request, state, route, price.model(), price, estimate);
        if (estimate > 0) ledger.hold(estimate);
        return new Attempt(t, null);
    }

    Attempt skip(String request, Route route, String reason) {
        ledger.decision(request, route.name(), reason);
        return new Attempt(null, reason);
    }

    private Ticket ticket(
            String request,
            State state,
            Route route,
            String alias,
            AiSettings.Price price,
            long estimate) {
        var t =
                new Ticket(
                        UUID.randomUUID().toString(),
                        request,
                        state.period(),
                        route,
                        alias,
                        price,
                        estimate);
        ledger.reserve(t, settings.krwPerUsd());
        return t;
    }

    @Transactional
    boolean dispatch(Ticket t, String s, Preference pref, String registeredTools) {
        State now = ledger.lock();
        var saved = ai.preference(s);
        // The current ticket already occupies its own share of reserved.
        var other =
                new State(
                        now.period(),
                        now.spent(),
                        now.reserved() - t.estimate(),
                        now.paidLocked(),
                        now.stopped(),
                        now.paidUntil(),
                        now.freeUntil(),
                        now.now());
        if (!ai.active(s, t.request())
                || (saved != null && !pref.equals(policy.resolve(saved)))
                || !t.period().equals(now.period())
                || policy.exclusion(other, pref, t.route()) != null
                || !t.price().equals(policy.price(pref, t.route()))
                || (t.route() == PAID && now.spent() + now.reserved() > settings.limit())) {
            if (ledger.finish(t.id(), "RESERVED", "VOID", 0, 0, 0L, 0, "REVOKED") == 1) {
                ledger.hold(-t.estimate());
                ledger.decision(t.request(), t.route().name(), "REVOKED");
            }
            return false;
        }
        if (ledger.send(t.id()) != 1) return false;
        ai.auditTools(t.request(), "TOOLS_REGISTERED", registeredTools);
        return true;
    }

    // Only failures before the HTTP request can safely release a hold without token counts.
    static boolean beforeSend(String reason) {
        return reason.equals("PROVIDER_DNS") || reason.equals("PROVIDER_TLS");
    }

    @Transactional
    long settle(Ticket t, int input, int output, long ms, String result) {
        ledger.lock();
        boolean unsent = beforeSend(result) && input == 0 && output == 0;
        boolean known = unsent || (input > 0 && output > 0);
        Long actual = known ? t.price().cost(input, output) : null;
        int changed =
                ledger.finish(
                        t.id(),
                        "SENDING",
                        unsent ? "VOID" : known ? "SETTLED" : "UNKNOWN",
                        known ? input : null,
                        known ? output : null,
                        actual,
                        ms,
                        result);
        if (changed == 0) return 0;
        if (known && t.route() == PAID) ledger.settle(t.estimate(), actual, settings.limit());
        // Settle and count in completion order under the same global row lock.
        boolean immediate = result.equals("HTTP_429") || result.equals("USAGE_MISSING");
        // Do not penalize harmless answer formatting. Invalid tool requests remain rate protected.
        boolean failed =
                immediate
                        || unsent
                        || result.equals("PROVIDER_ERROR")
                        || result.equals("AI_TOOL_REJECTED");
        ledger.recordOutcome(t.route(), failed, immediate);
        ledger.decision(t.request(), t.route().name(), result);
        return known ? actual : 0;
    }

    @Transactional
    void fallback(String request, String reason, long ms) {
        var state = ledger.lock();
        Ticket t = ticket(request, state, FALLBACK, "rules", settings.price("rules", FALLBACK), 0);
        ledger.finish(t.id(), "RESERVED", "SETTLED", 0, 0, 0L, ms, reason);
        ledger.decision(request, "FALLBACK", reason);
    }

    @Scheduled(fixedDelay = 60000)
    @Transactional
    void recover() {
        ledger.lock();
        if (ledger.stale() > 0) ledger.decision(null, "SYSTEM", "INTERRUPTED");
    }

    static BigDecimal usd(long micros) {
        return BigDecimal.valueOf(micros, 6);
    }
}
