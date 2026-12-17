package com.hotelflow;

import static com.hotelflow.AiBudgetGuardService.usd;
import static com.hotelflow.Problem.*;

import io.swagger.v3.oas.annotations.Hidden;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

@Hidden
@RestController
@RequestMapping("/api/ops-admin/ai")
class OpsAdminController {
    private final AiBudgetMapper ledger;
    private final AiSettings settings;
    private final AiMapper ai;
    private final AiRoutingPolicy routing;

    OpsAdminController(
            AiBudgetMapper ledger, AiSettings settings, AiMapper ai, AiRoutingPolicy routing) {
        this.ledger = ledger;
        this.settings = settings;
        this.ai = ai;
        this.routing = routing;
    }

    record AdminStatus(
            String period,
            String currentMonth,
            boolean stopped,
            boolean paidLocked,
            BigDecimal spentUsd,
            BigDecimal reservedUsd,
            BigDecimal limitUsd,
            int unknown,
            int pending,
            AiRoutingPolicy.ServerMode routingMode,
            List<AiMapper.Decision> history,
            List<AiRoutingPolicy.Route> activeRoutes) {}

    @GetMapping("/status")
    @Transactional(readOnly = true)
    AdminStatus status() {
        var state = ledger.state();
        var p =
                new AiRoutingPolicy.Preference(
                        AiRoutingPolicy.Mode.AUTO_PAID_FIRST,
                        settings.defaultModel(AiRoutingPolicy.Route.PAID));
        return new AdminStatus(
                state.period(),
                state.month(),
                state.stopped(),
                state.locked(settings.limit()),
                usd(state.spent()),
                usd(state.reserved()),
                usd(settings.limit()),
                ledger.unknown(state.period()),
                ledger.pending(state.period()),
                settings.routingMode(),
                ledger.adminHistory(),
                routing.candidates(p.mode()).stream()
                        .filter(r -> routing.exclusion(state, p, r) == null)
                        .toList());
    }

    enum Reason {
        INCIDENT,
        MAINTENANCE,
        BUDGET_REVIEW,
        VERIFIED
    }

    record Control(Reason reason) {}

    record Credits(String period, boolean creditsConfirmed, boolean reconciled) {}

    @PostMapping("/stop")
    @Transactional
    AdminStatus stop(@RequestBody(required = false) Control input) {
        return change(true, input);
    }

    @PostMapping("/resume")
    @Transactional
    AdminStatus resume(@RequestBody(required = false) Control input) {
        return change(false, input);
    }

    private AdminStatus change(boolean stop, Control input) {
        ledger.lock();
        ledger.stop(stop);
        String action = stop ? "STOP" : "RESUME";
        Reason reason =
                input == null || input.reason() == null
                        ? (stop ? Reason.INCIDENT : Reason.VERIFIED)
                        : input.reason();
        ledger.decision(null, action, reason.name());
        ai.audit(null, "ADMIN_" + action);
        return status();
    }

    @PostMapping("/credits")
    @Transactional
    AdminStatus credits(@RequestBody Credits input) {
        var state = ledger.lock();
        require(
                input.creditsConfirmed()
                        && input.reconciled()
                        && state.month().equals(input.period()),
                "AI_CREDIT_CONFIRM");
        check(
                input.period().compareTo(state.period()) > 0 && ledger.pending(state.period()) == 0,
                "AI_PERIOD_LOCK");
        ledger.decision(null, "PAID", "CLOSE_RECONCILED");
        ledger.newPeriod(input.period());
        ledger.decision(null, "PAID", "CREDITS_CONFIRMED");
        ai.audit(null, "ADMIN_CREDITS");
        return status();
    }
}
