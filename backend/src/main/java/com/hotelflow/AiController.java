package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.*;
import static com.hotelflow.AiRoutingPolicy.Route.*;
import static com.hotelflow.Problem.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.Instant;
import java.util.*;

@RestController
@SecurityRequirement(name = "sandbox")
@RequestMapping("/api")
class AiController {
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties("freeNoticeAcknowledged")
    record Question(
            @Schema(maxLength = 500, example = "현재 호텔의 청소 병목을 알려줘") String question,
            AxComparison.Selection comparison,
            Preference expectedPreference,
            AiConversation.Screen screen) {}

    record Budget(
            String period,
            BigDecimal spentUsd,
            BigDecimal remainingCreditUsd,
            BigDecimal thresholdUsd,
            BigDecimal reservedUsd,
            BigDecimal remainingBudgetUsd,
            boolean stopped,
            boolean currentMonth) {}

    record AiStatus(
            Budget budget,
            Preference preference,
            List<AiSettings.Model> allowedModels,
            List<String> pendingPaidModels,
            Instant pricesVerifiedAt,
            String effectiveModel,
            ServerMode routingMode,
            Route effectiveRoute,
            Map<Route, String> restrictions,
            String budgetStatus,
            int sessionRequests,
            int sessionLimit,
            AiMapper.Stats todayUtc,
            List<AiMapper.Decision> recent,
            String freeNotice,
            Instant updatedAt) {}

    private final AxComparison comparison;
    private final SandboxMapper boxes;
    private final BigDecimal monthlyCredit;
    private final AiMapper ai;
    private final AiSafety safety;
    private final AiSettings settings;
    private final AiBudgetMapper ledger;
    private final AiRoutingPolicy routing;
    private final AiBudgetGuardService guard;
    private final AiModelRunner runner;
    private final ObjectMapper json;

    AiController(
            AxComparison comparison,
            SandboxMapper boxes,
            @Value("${AI_MONTHLY_CREDIT_USD:10.00}") BigDecimal monthlyCredit,
            AiMapper ai,
            AiSafety safety,
            AiSettings settings,
            AiBudgetMapper ledger,
            AiRoutingPolicy routing,
            AiBudgetGuardService guard,
            AiModelRunner runner,
            ObjectMapper json) {
        this.comparison = comparison;
        this.boxes = boxes;
        this.monthlyCredit = monthlyCredit;
        this.ai = ai;
        this.safety = safety;
        this.settings = settings;
        this.ledger = ledger;
        this.routing = routing;
        this.guard = guard;
        this.runner = runner;
        this.json = json;
    }

    private Preference preference(String s) {
        return routing.resolve(ai.preference(s));
    }

    @Operation(summary = "내 AI 모드와 모델 ID 수정")
    @PatchMapping("/sandboxes/current/ai-preference")
    @Transactional(noRollbackFor = Problem.class)
    AiStatus update(Principal user, @RequestBody Preference input) {
        String s = user.getName();
        var previous = preference(s);
        require(input.mode() != null || input.model() != null, "INVALID_INPUT");
        Mode mode = input.mode() == null ? previous.mode() : input.mode();
        Route target = mode == Mode.FREE_ONLY ? FREE : PAID;
        String model =
                input.model() == null
                        ? routing.resolve(
                                        new Preference(
                                                mode,
                                                target == PAID
                                                        ? ai.paidModel(s)
                                                        : previous.model()))
                                .model()
                        : input.model();
        if (input.model() != null && !routing.selectable(model, target)) {
            ai.audit(null, "AI_MODEL_DENIED");
            throw new Problem(400, "AI_MODEL_DENIED");
        }
        ai.prefer(s, new Preference(mode, model));
        ai.audit(null, "PREFERENCE_UPDATED");
        return status(user);
    }

    @Operation(summary = "AI 경로와 제한 사유, 내 사용량 및 무료 전송 고지")
    @GetMapping("/ai/status")
    @Transactional(readOnly = true)
    AiStatus status(Principal user) {
        String s = user.getName();
        var p = preference(s);
        var state = ledger.state();
        Map<Route, String> reasons = new EnumMap<>(Route.class);
        for (Route route : List.of(PAID, FREE)) {
            var reason = routing.exclusion(state, p, route);
            if (reason != null) reasons.put(route, reason);
        }
        var route =
                routing.candidates(p.mode()).stream()
                        .filter(r -> !reasons.containsKey(r))
                        .findFirst()
                        .orElse(FALLBACK);
        String budget =
                state.locked(settings.limit())
                        ? "BLOCKED"
                        : (state.spent() + state.reserved()) * 10 >= settings.limit() * 9
                                ? "NEAR"
                                : "NORMAL";
        var spent = AiBudgetGuardService.usd(state.spent());
        var catalog = routing.snapshot();
        return new AiStatus(
                new Budget(
                        state.period(),
                        spent,
                        monthlyCredit.subtract(spent).max(BigDecimal.ZERO),
                        AiBudgetGuardService.usd(settings.limit()),
                        AiBudgetGuardService.usd(state.reserved()),
                        AiBudgetGuardService.usd(state.locked(settings.limit()) ? 0 :
                                Math.max(0, settings.limit() - state.spent() - state.reserved())),
                        state.stopped(),
                        state.month().equals(state.period())),
                p,
                catalog.models(),
                catalog.pending(),
                catalog.verifiedAt(),
                routing.modelId(p, route),
                settings.routingMode(),
                route,
                reasons,
                budget,
                ai.sessionCount(s),
                settings.sessionLimit(),
                ai.stats(s),
                ai.recent(s),
                AiSafety.FREE_NOTICE,
                state.now());
    }

    @Operation(
            summary = "현재 호텔 운영 분석 질문",
            description = "무료 전송 전에 무료 API 모드(가상 데이터 전용 — 개인정보 입력 금지) 안내를 확인하세요.")
    @PostMapping("/ai/chat")
    AiAnalysisResponse chat(
            Principal user,
            HttpServletRequest http,
            @RequestBody Question body,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        String s = user.getName();
        String q = body.question();
        if (q == null || q.isBlank() || q.length() > 500) {
            ai.audit(null, "AI_QUESTION_LENGTH");
            throw new Problem(400, "AI_QUESTION_LENGTH");
        }
        require(key == null || key.matches("[A-Za-z0-9._-]{1,100}"), "INVALID_IDEMPOTENCY_KEY");
        var selection = body.comparison();
        AxComparison.Frame frame = null;
        if (selection != null) {
            frame = comparison.capture(user, selection.scenario(), selection.reservationNo());
            check(
                    frame.version().equals(selection.version()) && frame.question().equals(q),
                    "AX_CHANGED");
        }
        var box = found(boxes.get(s));
        var fields = frame == null ? AiBookingQuestion.parse(q) : null;
        String screened = fields == null ? q : fields.screenedInput();
        var localReply = AiScope.localReply(screened, box.hotelName());
        var history =
                frame == null && localReply == null
                        ? AiDialogue.context(ai.history(s, 6))
                        : List.<AiMapper.Turn>of();
        var pref = preference(s);
        var state = ledger.state();
        boolean online =
                routing.candidates(pref.mode()).stream()
                        .anyMatch(route -> routing.exclusion(state, pref, route) == null);
        if (localReply == null && frame == null) localReply = AiScope.followUp(q, history, online);
        String question =
                localReply == AiScope.INPUT_BLOCKED || AiSafety.unsafe(screened)
                        ? AiSafety.REDACTED
                        : q.strip();
        var query =
                AiDialogue.Query.prepare(
                        question.replace(box.hotelName(), "현재 호텔"), history, frame != null, online);
        var conversation =
                AiConversation.resolve(
                        query.text(),
                        frame == null ? body.screen() : null,
                        history,
                        box.virtualNow().toLocalDate(),
                        safety);
        if (body.expectedPreference() != null)
            check(pref.equals(body.expectedPreference()), "AI_PREFERENCE_CHANGED");
        String fingerprint =
                History.hash(
                        q
                                + "|"
                                + (frame == null ? "" : frame.version())
                                + (body.screen() == null ? "" : "|" + body.screen()));
        AiBudgetGuardService.Admission admission;
        try {
            admission =
                    guard.admit(
                            s,
                            History.hash(http.getRemoteAddr()),
                            key == null ? UUID.randomUUID().toString() : History.hash(key),
                            fingerprint,
                            localReply != null
                                    || fields != null
                                    || query.local()
                                    || conversation.fact() != null);
        } catch (Problem denied) {
            ai.audit(null, denied.getMessage());
            throw denied;
        }
        if (admission.previous() != null)
            return json.convertValue(admission.previous().response(), AiAnalysisResponse.class);
        AiAnalysisResponse result;
        if (localReply != null) {
            result = runner.localReply(box, admission.request(), pref, localReply);
        } else if (fields != null) {
            result = runner.bookingReply(box, admission.request(), pref, fields, conversation);
        } else {
            result =
                    runner.run(
                            new SandboxContext(s),
                            admission.request(),
                            pref,
                            query,
                            frame,
                            conversation);
        }
        if (ai.save(s, admission.request(), question, json.valueToTree(result).toString()) != 1)
            throw new Problem(401, "SANDBOX_INVALID_OR_EXPIRED");
        return result;
    }

    @Operation(summary = "현재 체험의 질문과 답변 이력")
    @GetMapping("/ai/chat/history")
    List<AiMapper.Turn> history(Principal user) {
        return ai.history(user.getName(), 100);
    }
}
