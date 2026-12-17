package com.hotelflow;

import static com.hotelflow.AiAnalysisResponse.*;
import static com.hotelflow.AiBudgetGuardService.usd;
import static com.hotelflow.AiRoutingPolicy.*;
import static com.hotelflow.AiRoutingPolicy.Route.*;
import static com.hotelflow.Problem.require;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.errors.ApiException;

import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Service;

import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

@Service
class AiModelRunner {
    private final AiBudgetGuardService guard;
    private final GeminiGateway gateway;
    private final AiMapper ai;
    private final AiSafety safety;
    private final AiRoutingPolicy routing;
    private final AiSettings settings;
    private final AiReadService reads;
    private final PolicySearchService policies;
    private final ObjectMapper json;

    AiModelRunner(
            AiBudgetGuardService guard,
            GeminiGateway gateway,
            AiMapper ai,
            AiSafety safety,
            AiRoutingPolicy routing,
            AiSettings settings,
            AiReadService reads,
            PolicySearchService policies,
            ObjectMapper json) {
        this.guard = guard;
        this.gateway = gateway;
        this.ai = ai;
        this.safety = safety;
        this.routing = routing;
        this.settings = settings;
        this.reads = reads;
        this.policies = policies;
        this.json = json;
    }

    private static final int MAX_TOOLS = 4;
    private static final int MAX_INPUT_BYTES = 32768;

    private static final class Usage {
        int input, output, tools, calls;
        long micros;
        boolean uncertain;
        String reason = "MODE";
    }

    AiAnalysisResponse localReply(
            Hotel.Sandbox box, String request, Preference pref, AiScope reply) {
        long start = System.nanoTime();
        ai.audit(request, reply.name());
        guard.fallback(request, reply.name(), 0);
        return new AiAnalysisResponse(
                box.hotelName(),
                reply.responseText(box.hotelName()),
                "",
                List.of(),
                List.of(),
                List.of(),
                metadata(
                        request,
                        box.virtualNow(),
                        pref,
                        FALLBACK,
                        start,
                        new Usage(),
                        reply.name()));
    }

    AiAnalysisResponse run(
            SandboxContext context,
            String request,
            Preference pref,
            String question,
            List<AiMapper.Turn> history,
            AiDialogue.Lookup lookup,
            AiDialogue.StandardRoom standardRoom,
            AxComparison.Frame frame) {
        long start = System.nanoTime();
        if (standardRoom != null) {
            var quote = reads.standardQuote(context, standardRoom);
            var reason = "ROOM_QUOTE";
            ai.audit(request, reason);
            guard.fallback(request, reason, elapsed(start));
            var source =
                    new Source(
                            "S1",
                            "getRoomAvailability",
                            "스탠다드 요금 · 2인 1박",
                            quote.virtualAt(),
                            json.valueToTree(quote.offers()));
            return new AiAnalysisResponse(
                    quote.hotelName(),
                    AiDialogue.standardRateAnswer(quote),
                    "",
                    List.of(),
                    List.of(),
                    List.of(source),
                    metadata(
                            request,
                            quote.virtualAt(),
                            pref,
                            FALLBACK,
                            start,
                            new Usage(),
                            reason));
        }
        var base = frame == null ? reads.summary(context) : frame.base();
        if (frame != null) {
            var names = frame.sources().stream().map(Source::tool).distinct().toList();
            ai.auditTools(request, "LOCAL_READ", json.valueToTree(names).toString());
        }
        if (lookup != null) {
            var source =
                    new Source(
                            "S1",
                            "getOperationsSummary",
                            "운영 현황",
                            base.virtualAt(),
                            json.valueToTree(base.overview()));
            var sources = List.of(source);
            String answer =
                    AiDialogue.direct(question, base, sources, AiDialogue.Intent.GENERAL, "");
            if (lookup == AiDialogue.Lookup.REVENUE_REASON)
                answer += " 순매출은 해당 기간의 결제와 추가 결제를 합한 뒤 환불액을 뺀 금액입니다.";
            ai.auditTools(
                    request, "LOCAL_READ", json.valueToTree(List.of(source.tool())).toString());
            guard.fallback(request, lookup.name(), elapsed(start));
            return new AiAnalysisResponse(
                    base.hotelName(),
                    answer,
                    "",
                    List.of(),
                    List.of(),
                    sources,
                    metadata(
                            request,
                            base.virtualAt(),
                            pref,
                            FALLBACK,
                            start,
                            new Usage(),
                            lookup.name()));
        }
        boolean analysis = frame != null || AiDialogue.analysis(question);
        Usage usage = new Usage();
        if (question.contains("방금")
                && question.contains("예약")
                && safety.reservation(question) == null) {
            String latest = ai.latestUserReservation(context.id());
            if (latest != null) question += " " + latest;
        }
        // Unknown phrasing still reaches the model, without preloading hotel evidence.
        boolean operational =
                frame != null
                        || !AiSafety.topics(question).isEmpty()
                        || AiDialogue.revenue(question) != AiDialogue.Intent.GENERAL
                        || safety.reservation(question) != null;
        for (Route route : routing.candidates(pref.mode())) {
            String q = route == FREE ? safety.freeIntent(question) : question;
            if (route == FREE && q == null) {
                String why = "FREE_DATA_DENIED";
                guard.skip(request, route, why);
                ai.audit(request, why);
                if (usage.calls == 0 && usage.reason.equals("MODE")) usage.reason = why;
                continue;
            }
            var tools =
                    frame != null
                            ? frame.tools()
                            : new HotelAiReadTools(
                                    context,
                                    reads,
                                    policies,
                                    base,
                                    route == PAID ? safety.reservation(q) : null,
                                    json);
            if (frame == null && operational) tools.getOperationsSummary();
            var previous = route == PAID ? history : List.<AiMapper.Turn>of();
            var result =
                    attempt(
                            context,
                            request,
                            pref,
                            usage,
                            route,
                            q,
                            previous,
                            tools,
                            frame != null);
            if (result != null) {
                if (result.intent() == AiDialogue.Intent.OUT_OF_SCOPE) {
                    ai.audit(request, "OUT_OF_SCOPE");
                    return new AiAnalysisResponse(
                            base.hotelName(),
                            AiScope.OUT_OF_SCOPE.answer,
                            "",
                            List.of(),
                            List.of(),
                            List.of(),
                            metadata(
                                    request,
                                    base.virtualAt(),
                                    pref,
                                    route,
                                    start,
                                    usage,
                                    "OUT_OF_SCOPE"));
                }
                var sources =
                        tools.sources().stream()
                                .filter(
                                        e ->
                                                frame != null
                                                        || e.id().equals("S1")
                                                        || result.sourceIds().contains(e.id()))
                                .toList();
                String answer =
                        frame == null
                                ? AiDialogue.direct(
                                        question, base, sources, result.intent(), result.answer())
                                : result.answer();
                return new AiAnalysisResponse(
                        base.hotelName(),
                        answer,
                        analysis ? result.summary() : "",
                        analysis ? result.risks() : List.of(),
                        analysis ? result.recommendations() : List.of(),
                        sources,
                        metadata(request, base.virtualAt(), pref, route, start, usage, "OK"));
            }
            if (usage.reason.startsWith("AI_") || usage.calls >= MAX_TOOLS + 1) break;
        }
        guard.fallback(request, usage.reason, elapsed(start));
        if (!operational) {
            String answer =
                    usage.reason.equals("AI_OUTPUT_REJECTED")
                            ? "모델 답변을 검증하지 못했습니다. 확인하고 싶은 호텔 운영 항목을 말씀해 주세요."
                            : "호텔 운영이나 정책 중 어떤 내용을 확인할까요?";
            return new AiAnalysisResponse(
                    base.hotelName(),
                    answer,
                    "",
                    List.of(),
                    List.of(),
                    List.of(),
                    metadata(
                            request, base.virtualAt(), pref, FALLBACK, start, usage, usage.reason));
        }
        var w = base.overview().workload();
        List<String> risks = new ArrayList<>();
        if (w.overdue() > 0) risks.add("무단 퇴실 지연으로 다음 입실 준비가 늦어질 수 있습니다.");
        if (w.waiting() > 0) risks.add("청소 대기 객실이 있습니다.");
        if (w.stopped() > 0) risks.add("판매 중지 객실이 있습니다.");
        String traceNo =
                question.matches("(?s).*(추적|단계|방금|처리 과정).*") ? safety.reservation(question) : null;
        var local =
                frame != null
                        ? frame.tools()
                        : new HotelAiReadTools(context, reads, policies, base, traceNo, json);
        if (frame == null) {
            local.getOperationsSummary();
            local.localEvidence(question, needsRates(question));
        }
        var sources = local.sources();
        String text = summary(base);
        if (frame != null) {
            text = frame.localSummary();
        } else if (sources.size() > 1) {
            var names = sources.stream().skip(1).map(Source::tool).toList();
            ai.auditTools(request, "LOCAL_READ", json.valueToTree(names).toString());
            var extra = sources.get(1);
            if (extra.tool().equals("getReservationProcessTrace")) {
                text =
                        extra.data().isEmpty()
                                ? "현재 호텔에서 해당 예약을 찾지 못했습니다."
                                : safety.reservation(question) + " 예약의 처리 과정을 조회했습니다.";
            } else if (extra.tool().equals("getCleaningBottleneckAnalysis")) {
                var delayed = extra.data().path("preparation");
                text =
                        delayed.isEmpty()
                                ? "현재 15시 입실 준비가 지연될 것으로 예상되는 객실은 없습니다."
                                : "15시 입실 준비 지연 위험은 "
                                        + delayed.valueStream()
                                                .map(
                                                        r ->
                                                                r.path("room").asInt()
                                                                        + "호("
                                                                        + r.path("cause").asText()
                                                                        + ")")
                                                .collect(java.util.stream.Collectors.joining(", "))
                                        + "입니다.";
            } else if (extra.tool().equals("getRoomAvailability")
                    || extra.tool().equals("getTomorrowCapacityCheck")) {
                text = extra.section() + " 기준으로 조회했습니다.";
            }
        } else if (question.contains("방금") && question.contains("예약")) {
            text = "이 호텔에서 직접 만든 예약이 없습니다.";
        } else if (needsRates(question)) {
            text = "정확한 기간별 요금은 고객 체험에서 입실일과 인원을 선택해 확인해 주세요.";
        }
        if (analysis && text.equals(summary(base)) && risks.isEmpty())
            text = "현재 퇴실 지연, 청소 대기, 판매 중지로 인한 위험 징후는 없습니다.";
        return new AiAnalysisResponse(
                base.hotelName(),
                frame == null
                        ? AiDialogue.direct(
                                question, base, sources, AiDialogue.Intent.GENERAL, text)
                        : text,
                analysis && !text.equals(summary(base)) ? summary(base) : "",
                analysis ? risks : List.of(),
                analysis && !risks.isEmpty()
                        ? List.of("배정 캘린더와 청소 대기열에서 다음 입실 준비 시간을 확인하세요.")
                        : List.of(),
                sources,
                metadata(request, base.virtualAt(), pref, FALLBACK, start, usage, usage.reason));
    }

    private static boolean needsRates(String q) {
        return q.matches("(?s).*(요금|가격|금액|잔여|수량).*")
                && !q.contains("정책")
                && AiDialogue.revenue(q) == AiDialogue.Intent.GENERAL;
    }

    private AiSafety.Interpretation attempt(
            SandboxContext context,
            String request,
            Preference pref,
            Usage usage,
            Route route,
            String q,
            List<AiMapper.Turn> history,
            HotelAiReadTools tools,
            boolean frozen) {
        var callbacks = frozen ? List.<ToolCallback>of() : tools.callbacks();
        while (usage.calls < MAX_TOOLS + 1) {
            var available = usage.tools == MAX_TOOLS ? List.<ToolCallback>of() : callbacks;
            String data = safety.data(q, history, tools.sources());
            int bound = inputBound(data, available);
            if (bound > MAX_INPUT_BYTES) return blocked(request, usage, "AI_INPUT_LIMIT");
            var attempt = guard.reserve(context.id(), request, pref, route, bound);
            if (attempt.ticket() == null) {
                if (usage.calls == 0 || !attempt.reason().equals("UNAVAILABLE"))
                    usage.reason = attempt.reason();
                return null;
            }
            var ticket = attempt.ticket();
            var registered =
                    available.stream().map(c -> c.getToolDefinition().name()).sorted().toList();
            if (!guard.dispatch(
                    ticket, context.id(), pref, json.valueToTree(registered).toString())) {
                usage.reason = "REVOKED";
                return null;
            }
            usage.calls++;
            long start = System.nanoTime();
            ChatResponse response;
            AiCallMetrics metrics;
            try {
                response =
                        gateway.call(
                                route, ticket.price().model(), AiSafety.SYSTEM, data, available);
                metrics = AiCallMetrics.from(response);
            } catch (RuntimeException failure) {
                String reason = errorCode(failure);
                AiCallMetrics.from(null).warn(usage.calls, reason);
                guard.settle(ticket, 0, 0, elapsed(start), reason);
                usage.uncertain = true;
                usage.reason = reason;
                return null;
            }
            int input = metrics.prompt();
            int output = metrics.output();
            if (input <= 0 || output <= 0) {
                metrics.warn(usage.calls, "USAGE_MISSING");
                guard.settle(ticket, 0, 0, elapsed(start), "USAGE_MISSING");
                usage.uncertain = true;
                usage.reason = "USAGE_MISSING";
                return null;
            }
            usage.input += input;
            usage.output += output;
            var modelMs = elapsed(start);
            AiSafety.Interpretation answer = null;
            String outcome = "OK";
            try {
                require(response.getResult() != null, "AI_EMPTY");
                var message = response.getResult().getOutput();
                if (!message.hasToolCalls()) {
                    answer = safety.validate(message.getText(), tools.sources());
                    var cited = answer.sourceIds();
                    // AX always returns its complete, server-verified evidence frame.
                    if (answer.intent() != AiDialogue.Intent.OUT_OF_SCOPE) {
                        if (!frozen) {
                            var tomorrow = HotelAiReadTools.tomorrowGuests(q);
                            if (tomorrow.isPresent())
                                require(
                                        tools.citedTomorrow(cited, tomorrow.getAsInt()),
                                        "AI_OUTPUT");
                        }
                        if (needsRates(q))
                            require(
                                    tools.sources().stream()
                                            .anyMatch(
                                                    source ->
                                                            cited.contains(source.id())
                                                                    && Set.of(
                                                                                    "getRoomAvailability",
                                                                                    "getTomorrowCapacityCheck")
                                                                            .contains(
                                                                                    source.tool())),
                                    "AI_OUTPUT");
                        if (safety.reservation(q) != null)
                            require(
                                    tools.sources().stream()
                                            .anyMatch(
                                                    source ->
                                                            cited.contains(source.id())
                                                                    && source.tool()
                                                                            .equals(
                                                                                    "getReservationProcessTrace")),
                                    "AI_OUTPUT");
                    }
                } else {
                    outcome = "TOOL";
                    require(
                            usage.tools + message.getToolCalls().size() <= MAX_TOOLS,
                            "AI_TOOL_LIMIT");
                    for (var call : message.getToolCalls()) {
                        usage.tools++;
                        // Never persist untrusted names, arguments, or tool results.
                        if (!registered.contains(call.name()))
                            throw new Problem(400, "AI_TOOL_DENIED");
                        String name = json.valueToTree(List.of(call.name())).toString();
                        try {
                            tools.execute(available, call.name(), call.arguments());
                        } catch (Exception invalid) {
                            ai.auditTools(request, "TOOL_ARGUMENT_REJECTED", name);
                            throw invalid;
                        }
                        ai.auditTools(request, "TOOL_CALLED", name);
                    }
                }
            } catch (Exception invalid) {
                outcome = outcome.equals("TOOL") ? "AI_TOOL_REJECTED" : "AI_OUTPUT_REJECTED";
                metrics.warn(usage.calls, outcome);
            }
            usage.micros += guard.settle(ticket, input, output, modelMs, outcome);
            if (outcome.startsWith("AI_")) return blocked(request, usage, outcome);
            if (answer != null) return answer;
        }
        return blocked(request, usage, "AI_TOOL_LIMIT");
    }

    // UTF-8 bytes upper-bound text tokens. Add system, full schemas and framing on every round.
    static int inputBound(String data, List<ToolCallback> tools) {
        int size = 2048 + bytes(AiSafety.SYSTEM) + bytes(data);
        for (var callback : tools) {
            var t = callback.getToolDefinition();
            size += 256 + bytes(t.name()) + bytes(t.description()) + bytes(t.inputSchema());
        }
        return size;
    }

    private static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private AiSafety.Interpretation blocked(String request, Usage usage, String code) {
        usage.reason = code;
        ai.audit(request, code);
        return null;
    }

    private static String errorCode(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause())
            if (cause instanceof ApiException api && api.code() == 429) return "HTTP_429";
        return "PROVIDER_ERROR";
    }

    private Metadata metadata(
            String request,
            java.time.LocalDateTime virtualAt,
            Preference pref,
            Route route,
            long start,
            Usage usage,
            String reason) {
        var cost = usd(route == PAID ? usage.micros : 0);
        return new Metadata(
                request,
                virtualAt,
                Instant.now(),
                pref.mode(),
                route,
                route == FALLBACK ? "rules" : settings.price(pref.model(), route).model(),
                elapsed(start),
                usage.input,
                usage.output,
                cost,
                cost.multiply(settings.krwPerUsd()).setScale(6, RoundingMode.UP),
                usd(route == PAID ? 0 : usage.micros),
                usage.uncertain,
                reason);
    }

    private static long elapsed(long start) {
        return (System.nanoTime() - start) / 1000000;
    }

    private static String summary(AiReadService.Snapshot base) {
        var m = base.overview().metrics();
        var w = base.overview().workload();
        return String.format(
                Locale.ROOT,
                "점유율 %.1f%% (%d/%d실), 즉시 입실 가능 %d실(1인 1박), 퇴실 지연 %d실, 청소 대기 %d실.",
                m.occupancyRate() * 100,
                m.occupied(),
                m.rooms(),
                base.overview().readyNow(),
                w.overdue(),
                w.waiting());
    }
}
