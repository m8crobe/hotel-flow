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
    private final AiRoomService rooms;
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
            AiRoomService rooms,
            PolicySearchService policies,
            ObjectMapper json) {
        this.guard = guard;
        this.gateway = gateway;
        this.ai = ai;
        this.safety = safety;
        this.routing = routing;
        this.settings = settings;
        this.reads = reads;
        this.rooms = rooms;
        this.policies = policies;
        this.json = json;
    }

    private static final int MAX_TOOLS = 4;
    static final int MAX_INPUT_BYTES = 32768;

    private static final class Usage {
        int input, output, tools, calls;
        long micros;
        boolean uncertain;
        String reason = "MODE";
        String switchReason;
        String bookingRef;
        String providerModel;
        String requestedModel;
        final Map<String, Object> selection = new LinkedHashMap<>();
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

    AiAnalysisResponse bookingReply(
            Hotel.Sandbox box,
            String request,
            Preference pref,
            AiBookingQuestion fields,
            AiConversation conversation) {
        long start = System.nanoTime();
        var details =
                reads.bookingDetails(
                        new SandboxContext(box.sandboxId()), fields, safety, conversation);
        var usage = new Usage();
        usage.bookingRef = details.reference();
        String reason = "BOOKING_DETAILS";
        ai.audit(request, reason);
        guard.fallback(request, reason, elapsed(start));
        return new AiAnalysisResponse(
                box.hotelName(),
                details.text(),
                "",
                List.of(),
                List.of(),
                List.of(),
                metadata(request, box.virtualNow(), pref, FALLBACK, start, usage, reason));
    }

    AiAnalysisResponse run(
            SandboxContext context,
            String request,
            Preference pref,
            AiDialogue.Query query,
            AxComparison.Frame frame,
            AiConversation conversation) {
        long start = System.nanoTime();
        String question = query.text();
        var lookup = query.lookup();
        if (conversation.fact() != null)
            return factReply(context, request, pref, query, conversation, start);
        if (query.room() != null && query.local())
            return roomReply(context, request, pref, query.room(), start, new Usage());
        var base = frame == null ? reads.summary(context) : frame.base();
        if (frame != null) {
            var names = frame.sources().stream().map(Source::tool).distinct().toList();
            ai.auditTools(request, "LOCAL_READ", json.valueToTree(names).toString());
        }
        if (lookup != null) {
            com.fasterxml.jackson.databind.node.ObjectNode data = json.valueToTree(base.overview());
            if (lookup == AiDialogue.Lookup.REVENUE || lookup == AiDialogue.Lookup.REVENUE_REASON)
                data.put("salesPeriod", AiDialogue.revenue(question).name());
            var source = new Source("S1", "getOperationsSummary", "운영 현황", base.virtualAt(), data);
            var sources = List.of(source);
            String answer = AiDialogue.lookupAnswer(lookup, question, base, sources);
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
        if (AiDialogue.latestBooking(question) && safety.reservation(question) == null) {
            String latest = ai.latestReservation(context.id(), AiDialogue.bookingActor(question));
            if (latest != null) question += " " + latest;
        }
        if (frame == null) {
            var screen = conversation.screen();
            if (screen != null) {
                usage.selection.put("screen", screen.view());
                if (screen.room() != null)
                    reads.roomStatus(context).stream()
                            .filter(r -> r.room() == screen.room())
                            .findFirst()
                            .ifPresent(room -> usage.selection.put("room", room));
            }
            String key = safety.reservation(question);
            if (key == null && !AiDialogue.latestBooking(question)) key = conversation.booking();
            if (key != null) {
                var booking = reads.selectedBooking(context, key);
                if (booking != null) {
                    usage.selection.put("booking", booking);
                    usage.bookingRef = key;
                }
            }
        }
        // Refresh the last dashboard read for short follow-ups. A past amount is never
        // trusted as evidence for the current answer.
        boolean refreshSummary =
                !query.history().isEmpty()
                        && query.history()
                                .getLast()
                                .response()
                                .at("/sources/0/tool")
                                .asText()
                                .equals("getOperationsSummary");
        boolean operational =
                frame != null
                        || !AiSafety.topics(question).isEmpty()
                        || AiDialogue.revenue(question) != AiDialogue.Intent.GENERAL
                        || safety.reservation(question) != null;
        for (Route route : routing.candidates(pref.mode())) {
            // Free calls receive the current screened sentence, never the conversation
            // or a booking number added by the server during reference resolution.
            String no = safety.reservation(question);
            if (no == null && wantsTrace(question)) no = usage.bookingRef;
            String q = route == FREE ? safety.withoutReservation(query.input()) : query.input();
            if (route == PAID && no != null && safety.reservation(q) == null) q += " " + no;
            if (route == FREE && AiSafety.unsafe(q)) {
                String why = "FREE_DATA_DENIED";
                guard.skip(request, route, why);
                ai.audit(request, why);
                if (usage.calls == 0) usage.reason = why;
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
            // The historical tool already supplies period figures and coverage.
            if (frame == null
                    && (operational || refreshSummary)
                    && AiDialogue.revenue(question) != AiDialogue.Intent.REVENUE_PERIOD)
                tools.getOperationsSummary();
            if (route == FREE && frame == null && no != null) {
                var steps = reads.trace(context, no);
                if (steps.isEmpty()) {
                    usage.reason = "BOOKING_NOT_FOUND";
                    ai.audit(request, usage.reason);
                    break;
                }
                tools.includeTrace(steps);
                ai.auditTools(
                        request,
                        "LOCAL_READ",
                        json.valueToTree(List.of("getReservationProcessTrace")).toString());
            }

            var result =
                    attempt(
                            context,
                            request,
                            pref,
                            usage,
                            route,
                            q,
                            query.history(),
                            tools,
                            frame != null,
                            analysis);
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
                var sources = tools.sources();
                if (sources.stream().anyMatch(source -> source.tool().equals("searchReservations")))
                    usage.bookingRef = tools.singleResult();
                String answer = result.answer().replace("[호텔명]", base.hotelName());
                // Only supplement a missing ledger figure. Never replace the model's explanation.
                if (frame == null
                        && AiDialogue.revenue(query.input()) != AiDialogue.Intent.GENERAL
                        && !answer.matches("(?s).*\\d[0-9,]*\\s*원.*")
                        && !answer.contains("알 수 없")
                        && !answer.endsWith("?")
                        && sources.size() == 1
                        && sources.getFirst().tool().equals("getOperationsSummary")
                        && analysis) {
                    answer = AiDialogue.direct(query.input(), base, sources, answer);
                }
                return new AiAnalysisResponse(
                        base.hotelName(),
                        answer,
                        result.summary(),
                        analysis ? result.risks() : List.of(),
                        analysis ? result.recommendations() : List.of(),
                        sources,
                        metadata(request, base.virtualAt(), pref, route, start, usage, "OK"));
            }
            if (usage.reason.startsWith("AI_") || usage.calls >= MAX_TOOLS + 1) break;
            usage.switchReason = usage.reason;
        }
        if (query.room() != null)
            return roomReply(context, request, pref, query.room(), start, usage);
        guard.fallback(request, usage.reason, elapsed(start));
        if (!operational
                || usage.reason.equals("BOOKING_NOT_FOUND")
                || usage.reason.equals("FREE_DATA_DENIED")) {
            String answer =
                    switch (usage.reason) {
                        case "FREE_DATA_DENIED" -> "보호 정보가 포함되어 무료 모델에 질문을 보내지 않았습니다.";
                        case "BOOKING_NOT_FOUND" -> "현재 호텔에서 해당 예약을 찾지 못했습니다.";
                        case "AI_OUTPUT_TRUNCATED" -> "출력 한도에 도달해 답변을 끝까지 받지 못했습니다.";
                        case "AI_OUTPUT_UNSAFE", "AI_OUTPUT_BLOCKED" ->
                                "보호 정보가 포함될 수 있어 답변을 표시하지 않았습니다.";
                        default -> unavailable(usage.reason);
                    };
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
                usage.reason.equals("AI_TOOL_REJECTED") ? null : safety.reservation(question);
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
        } else if (AiDialogue.latestBooking(question)) {
            text =
                    AiDialogue.bookingActor(question) == Hotel.Actor.USER
                            ? "이 호텔에서 직접 만든 예약이 없습니다."
                            : "현재 호텔에서 해당 조건에 맞는 예약을 찾지 못했습니다.";
        } else if (needsRates(question)) {
            text = "정확한 기간별 요금은 고객 체험에서 입실일과 인원을 선택해 확인해 주세요.";
        }
        if (frame == null
                && text.equals(summary(base))
                && AiDialogue.revenue(question) == AiDialogue.Intent.GENERAL
                && !question.matches("(?s).*(현황|요약|운영|점유율|공실|빈 방|빈방|입실|지연|대기|병목).*")) {
            text = unavailable(usage.reason);
            risks.clear();
        }
        if (analysis && text.equals(summary(base)) && risks.isEmpty())
            text = "현재 퇴실 지연, 청소 대기, 판매 중지로 인한 위험 징후는 없습니다.";
        return new AiAnalysisResponse(
                base.hotelName(),
                frame == null ? AiDialogue.direct(question, base, sources, text) : text,
                analysis && !text.equals(summary(base)) ? summary(base) : "",
                analysis ? risks : List.of(),
                analysis && !risks.isEmpty()
                        ? List.of("배정 캘린더와 청소 대기열에서 다음 입실 준비 시간을 확인하세요.")
                        : List.of(),
                sources,
                metadata(request, base.virtualAt(), pref, FALLBACK, start, usage, usage.reason));
    }

    private static String unavailable(String reason) {
        return switch (reason) {
            case "MODE" -> "지금은 기본 조회 모드예요. 자유롭게 질문하려면 AI 모드를 자동 또는 무료로 바꿔 주세요.";
            case "KILL_SWITCH" -> "운영자가 AI 답변을 잠시 중단했습니다. 기본 호텔 정보와 운영 수치는 계속 조회할 수 있어요.";
            case "MODEL_PRICE_LIMIT" -> "선택한 모델이 체험 단가 상한을 초과했어요. 다른 모델을 선택해 주세요.";
            case "UNAVAILABLE" ->
                    "현재 연결된 AI 모델이 없어 이 질문을 해석하기 어려워요. 호텔 시각, 점유율, 매출 등은 바로 조회할 수 있어요.";
            case "AI_TOOL_REPEAT", "AI_TOOL_LIMIT" ->
                    "이번 조회 범위에서 결론을 내리지 못했어요. 확인할 기간이나 대상을 좁혀 주세요.";
            case "PROVIDER_DNS", "PROVIDER_TLS", "PROVIDER_ERROR" ->
                    "호텔 서버에서 AI 서비스에 연결하지 못했어요. 호텔 시각, 매출, 객실 수는 바로 확인할 수 있어요.";
            case "COOLDOWN" -> "AI 호출을 잠시 쉬고 있어요. 기본 조회는 계속 이용할 수 있어요.";
            case "HTTP_429", "DAILY_LIMIT" -> "AI 호출 한도에 도달했어요. 기본 조회는 계속 이용할 수 있어요.";
            default -> "이번 질문에 대한 AI 답변을 받지 못했어요. 잠시 후 다시 시도해 주세요.";
        };
    }

    private AiAnalysisResponse factReply(
            SandboxContext context,
            String request,
            Preference pref,
            AiDialogue.Query query,
            AiConversation conversation,
            long start) {
        var usage = new Usage();
        var sources = new ArrayList<Source>();
        var facts = reads.facts(context, conversation);
        var at = facts.box();
        String reason;
        String text;
        if (conversation.fact() == AiConversation.Fact.PERIOD_SALES) {
            var span = conversation.sales();
            var report = facts.sales();
            String label =
                    span.from().equals(span.to())
                            ? span.from().toString()
                            : span.from() + " ~ " + span.to();
            com.fasterxml.jackson.databind.node.ObjectNode evidence = json.valueToTree(report);
            evidence.put("metric", span.measure().label);
            if (report.totals() != null) {
                var point =
                        switch (span.measure()) {
                            case HIGHEST -> report.totals().highest();
                            case LOWEST -> report.totals().lowest();
                            default -> null;
                        };
                if (point != null) evidence.put("selectedDate", point.date().toString());
                if (span.measure() == AiStatistics.Measure.PREVIOUS_DAY
                        || span.measure() == AiStatistics.Measure.PREVIOUS_RECEIPTS)
                    evidence.put("selectedDate", span.to().toString());
            }
            sources.add(new Source("S1", "getPeriodStatistics", label, at.virtualNow(), evidence));
            text = AiStatistics.answer(span, report);
            reason = report.totals() == null ? "NO_STATISTICS" : "PERIOD_STATISTICS";
        } else {
            var selected = facts.selected();
            var actor = AiDialogue.bookingActor(query.input());
            if (selected == null
                    || actor != null && !actor.name().equals(selected.stay().actorType())) {
                text = "해당 조건의 예약을 찾지 못했습니다. 확인할 예약번호를 알려 주세요.";
                reason = "BOOKING_NOT_FOUND";
            } else {
                var r = selected.stay();
                usage.bookingRef = r.reservationNo();
                sources.add(
                        new Source(
                                "S1",
                                "searchReservations",
                                "예약 일정과 정산",
                                at.virtualNow(),
                                json.valueToTree(selected)));
                text = r.reservationNo() + " " + r.name() + " 예약은 ";
                if (conversation.fact() == AiConversation.Fact.PAID_AMOUNT) {
                    text +=
                            "결제 "
                                    + AiDialogue.won(r.paidKrw())
                                    + ", 환불 "
                                    + AiDialogue.won(r.refundedKrw())
                                    + ", 실결제 "
                                    + AiDialogue.won(r.paidKrw() - r.refundedKrw())
                                    + "입니다.";
                } else {
                    text += r.arrival() + " 입실, " + r.dueAt().toLocalDate() + " 퇴실 일정입니다.";
                    if (r.bookedAt() != null)
                        text += " 예약 접수일은 " + r.bookedAt().toLocalDate() + "입니다.";
                }
                reason = "BOOKING_DETAILS";
            }
        }
        ai.auditTools(
                request,
                "LOCAL_READ",
                json.valueToTree(
                                List.of(
                                        conversation.sales() != null
                                                ? "getPeriodStatistics"
                                                : "searchReservations"))
                        .toString());
        guard.fallback(request, reason, elapsed(start));
        return new AiAnalysisResponse(
                at.hotelName(),
                text,
                "",
                List.of(),
                List.of(),
                sources,
                metadata(request, at.virtualNow(), pref, FALLBACK, start, usage, reason));
    }

    private AiAnalysisResponse roomReply(
            SandboxContext context,
            String request,
            Preference pref,
            AiRoomQuestion room,
            long start,
            Usage usage) {

        var reply = rooms.lookup(context, room);
        var reason = reply.reason();
        List<Source> sources = List.of();
        if (!reply.section().isEmpty()) {
            String tool =
                    switch (reason) {
                        case "ROOM_STATUS" -> "getRoomStatus";
                        case "ROOM_NEXT" -> "findFirstAvailableStay";
                        default -> "getRoomAvailability";
                    };
            sources =
                    List.of(
                            new Source(
                                    "S1",
                                    tool,
                                    reply.section(),
                                    reply.at(),
                                    json.valueToTree(reply.evidence())));
            ai.auditTools(request, "LOCAL_READ", json.valueToTree(List.of(tool)).toString());
        }
        if (usage.calls > 0) reason = usage.reason;
        guard.fallback(request, reason, elapsed(start));
        return new AiAnalysisResponse(
                reply.hotelName(),
                reply.answer(),
                "",
                List.of(),
                List.of(),
                sources,
                metadata(request, reply.at(), pref, FALLBACK, start, usage, reason));
    }

    private static boolean needsRates(String q) {
        return q.matches("(?s).*(객실|숙박|스탠다드|디럭스|패밀리|스위트|더블|트윈).*")
                && q.matches("(?s).*(요금|가격|잔여|금액|수량).*")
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
            boolean frozen,
            boolean detailed) {
        var callbacks = frozen ? List.<ToolCallback>of() : tools.callbacks();
        var performed = new HashSet<Map.Entry<String, com.fasterxml.jackson.databind.JsonNode>>();
        boolean finishOnly = false;
        while (usage.calls < MAX_TOOLS + 1) {
            var available =
                    finishOnly || usage.tools == MAX_TOOLS || usage.calls == MAX_TOOLS
                            ? List.<ToolCallback>of()
                            : callbacks;
            String data =
                    safety.data(
                            q,
                            history,
                            tools.sources(),
                            tools.virtualAt(),
                            route == FREE,
                            usage.selection);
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
            usage.requestedModel = ticket.price().model();
            usage.calls++;
            long start = System.nanoTime();
            ChatResponse response;
            AiCallMetrics metrics;
            try {
                response =
                        gateway.call(
                                route, ticket.price().model(), AiSafety.SYSTEM, data, available);
                metrics = AiCallMetrics.from(response);
                String version = response == null ? null : response.getMetadata().getModel();
                usage.providerModel =
                        version != null && version.matches("gemini-[A-Za-z0-9._-]{1,90}")
                                ? version
                                : null;
            } catch (RuntimeException failure) {
                String reason = errorCode(failure);
                AiCallMetrics.from(null).warn(usage.calls, reason);
                guard.settle(ticket, 0, 0, elapsed(start), reason);
                usage.uncertain |= !AiBudgetGuardService.beforeSend(reason);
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
                require(
                        Set.of("STOP", "UNKNOWN", "MAX_TOKENS").contains(metrics.finish()),
                        "AI_OUTPUT_BLOCKED");
                var message = response.getResult().getOutput();
                if (!message.hasToolCalls()) {
                    answer = safety.read(message.getText(), detailed, metrics, usage.calls);
                    if (!frozen
                            && answer.intent() != AiDialogue.Intent.OUT_OF_SCOPE
                            && !answer.answer().endsWith("?")
                            && !answer.answer().contains("알 수 없")) {
                        require(hasEvidence(q, tools, usage), "AI_OUTPUT_REJECTED");
                    }
                    answer =
                            AiSafety.grounded(
                                    answer,
                                    tools.sources(),
                                    json.valueToTree(usage.selection),
                                    metrics,
                                    usage.calls);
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
                        // Never execute the same read twice. Arguments stay in memory.
                        if (call.arguments() == null || call.arguments().length() > 512)
                            throw new Problem(400, "AI_TOOL_ARGUMENT");
                        if (!performed.add(
                                Map.entry(call.name(), json.readTree(call.arguments())))) {
                            outcome = "AI_TOOL_REPEAT";
                            metrics.warn(usage.calls, outcome);
                            break;
                        }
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
                if (outcome.equals("TOOL")) outcome = "AI_TOOL_REJECTED";
                else if (invalid instanceof Problem p) outcome = p.getMessage();
                else outcome = "AI_OUTPUT_FORMAT";
                metrics.warn(usage.calls, outcome);
            }
            usage.micros += guard.settle(ticket, input, output, modelMs, outcome);
            if (outcome.equals("AI_TOOL_REPEAT")
                    && !finishOnly
                    && !tools.sources().isEmpty()
                    && usage.calls < MAX_TOOLS + 1) {
                // Keep the evidence. The remaining answer-only round has no tools and
                // goes through the same reservation, spend and safety checks.
                ai.audit(request, outcome);
                finishOnly = true;
                continue;
            }
            if (outcome.startsWith("AI_")) return blocked(request, usage, outcome);
            if (answer != null) return answer;
        }
        return blocked(request, usage, "AI_TOOL_LIMIT");
    }

    // Verify what the server actually read. No citation formatting is required from the model.
    private static boolean wantsTrace(String question) {
        return question.matches("(?s).*(단계|추적|이력|과정|타임라인|처리내역).*");
    }

    private boolean hasEvidence(String q, HotelAiReadTools tools, Usage usage) {
        var tomorrow = HotelAiReadTools.tomorrowGuests(q);
        if (tomorrow.isPresent() && !tools.checkedTomorrow(tomorrow.getAsInt())) return false;
        var names = tools.sources().stream().map(Source::tool).toList();
        if (needsRates(q)
                && !names.contains("getHotelOperations")
                && !names.contains("getRoomAvailability")
                && !names.contains("getTomorrowCapacityCheck")
                && !names.contains("findFirstAvailableStay")) return false;
        var requested = safety.reservation(q);
        return requested == null
                || names.contains("getReservationProcessTrace")
                || (requested.equals(usage.bookingRef) && !wantsTrace(q));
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

    static String errorCode(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ApiException api && api.code() == 429) return "HTTP_429";
            if (cause instanceof java.net.UnknownHostException) return "PROVIDER_DNS";
            if (cause instanceof javax.net.ssl.SSLHandshakeException) return "PROVIDER_TLS";
        }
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
                route == FALLBACK ? "rules" : usage.requestedModel,
                elapsed(start),
                usage.input,
                usage.output,
                cost,
                cost.multiply(settings.krwPerUsd()).setScale(6, RoundingMode.UP),
                usd(route == PAID ? 0 : usage.micros),
                usage.uncertain,
                reason,
                pref.model(),
                route == FREE && pref.mode() == Mode.AUTO_PAID_FIRST
                        ? Objects.requireNonNullElse(usage.switchReason, "FREE_FIRST")
                        : null,
                usage.bookingRef,
                route == FALLBACK ? null : usage.providerModel);
    }

    private static long elapsed(long start) {
        return (System.nanoTime() - start) / 1000000;
    }

    private static String summary(AiReadService.Snapshot base) {
        var m = base.overview().metrics();
        var w = base.overview().workload();
        return String.format(
                Locale.ROOT,
                "점유율 %.1f%% (%d/%d실), 즉시 입실 가능 %d실(1인 1박), 퇴실 지연 %d실, 청소 대기 %d실입니다. 호텔 전체 예약은 %d건이고"
                        + " 현재 투숙객은 %d명, 근무 직원은 %d명입니다.",
                m.occupancyRate() * 100,
                m.occupied(),
                m.rooms(),
                base.overview().readyNow(),
                w.overdue(),
                w.waiting(),
                m.reservations(),
                base.overview().bookingsByActor().stream()
                        .mapToLong(AiMapper.BookingTotals::inHouseGuests)
                        .sum(),
                base.overview().staff().size());
    }
}
