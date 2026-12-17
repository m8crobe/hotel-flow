package com.hotelflow;

import static com.hotelflow.AiAnalysisResponse.Source;
import static com.hotelflow.Problem.require;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

/**
 * One instance per route attempt. Neither the context nor the allowed reservation is model input.
 */
final class HotelAiReadTools {
    private static final Set<String> READ_ONLY =
            Set.of(
                    "getOperationsSummary",
                    "getRoomAvailability",
                    "getOverdueCheckouts",
                    "getCleaningBottleneckAnalysis",
                    "getTomorrowCapacityCheck",
                    "getPeriodStatistics",
                    "getReservationProcessTrace",
                    "searchHotelPolicies");

    private final SandboxContext context;
    private final AiReadService reads;
    private final PolicySearchService policies;
    private final AiReadService.Snapshot base;
    private final String allowedReservation;
    private final ObjectMapper json;
    private java.time.LocalDateTime at;
    private final List<Source> evidence = new ArrayList<>();
    private final Map<String, Integer> tomorrowGuestCounts = new HashMap<>();

    HotelAiReadTools(
            SandboxContext context,
            AiReadService reads,
            PolicySearchService policies,
            AiReadService.Snapshot base,
            String allowedReservation,
            ObjectMapper json) {
        this.context = context;
        this.reads = reads;
        this.policies = policies;
        this.base = base;
        this.allowedReservation = allowedReservation;
        this.json = json;
        at = base.virtualAt();
    }

    List<Source> sources() {
        return List.copyOf(evidence);
    }

    List<ToolCallback> callbacks() {
        return Arrays.stream(ToolCallbacks.from(this))
                .filter(c -> READ_ONLY.contains(c.getToolDefinition().name()))
                .filter(
                        c ->
                                allowedReservation != null
                                        || !c.getToolDefinition()
                                                .name()
                                                .equals("getReservationProcessTrace"))
                .toList();
    }

    void execute(List<ToolCallback> allowed, String name, String raw) throws java.io.IOException {
        ToolCallback callback =
                allowed.stream()
                        .filter(t -> t.getToolDefinition().name().equals(name))
                        .findFirst()
                        .orElseThrow(() -> new Problem(400, "AI_TOOL_DENIED"));
        require(raw != null && raw.length() <= 512, "AI_TOOL_ARGUMENT");
        JsonNode args =
                json.reader()
                        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                        .readTree(raw);
        JsonNode fields =
                json.readTree(callback.getToolDefinition().inputSchema()).path("properties");
        require(args.isObject() && args.size() == fields.size(), "AI_TOOL_ARGUMENT");
        for (var entry : args.properties()) {
            JsonNode value = entry.getValue();
            String type = fields.path(entry.getKey()).path("type").asText();
            if (type.equals("integer")
                    && value.isNumber()
                    && value.canConvertToExactIntegral()
                    && value.canConvertToInt()) {
                ((ObjectNode) args).put(entry.getKey(), value.intValue());
            } else
                require(
                        type.equals("string") && value.isTextual() && value.asText().length() <= 60,
                        "AI_TOOL_ARGUMENT");
        }
        reads.inSnapshot(
                context,
                now -> {
                    at = now;
                    callback.call(args.toString());
                });
    }

    private String add(String name, String section, Object data) {
        var source =
                new Source("S" + (evidence.size() + 1), name, section, at, json.valueToTree(data));
        evidence.add(source);
        return source.data().toString();
    }

    @Tool(description = "현재 점유율, 1인 1박 즉시 입실 가능 수, 입퇴실, 오늘·이번 달 순매출, 누적 결제·환불·순매출(원)과 청소 현황")
    public String getOperationsSummary() {
        return add(
                "getOperationsSummary",
                "운영 현황",
                at.equals(base.virtualAt()) ? base.overview() : reads.summary(context).overview());
    }

    @Tool(
            description =
                    "가상 오늘부터 1년 내 arrival, departure(YYYY-MM-DD), 1~31박, guestCount 1~4명 상품별 가용 객실과"
                            + " 총액")
    public String getRoomAvailability(String arrival, String departure, int guestCount) {
        var rows = reads.capacity(context, date(arrival), date(departure), guestCount);
        return add(
                "getRoomAvailability",
                arrival + " ~ " + departure + " · " + guestCount + "인",
                rows);
    }

    @Tool(description = "현재 무단 퇴실 지연 객실과 예정 시각, 다음 입실일")
    public String getOverdueCheckouts() {
        return add("getOverdueCheckouts", "무단 지연", reads.overdue(context));
    }

    @Tool(description = "청소 대기, 평균 대기 분, 가용 직원 및 지연 객실 수")
    public String getCleaningBottleneckAnalysis() {
        return add("getCleaningBottleneckAnalysis", "청소 병목", reads.cleaning(context));
    }

    @Tool(description = "내일 1박 guestCount 1~4명 기준 수용 가능 객실과 확보분")
    public String getTomorrowCapacityCheck(int guestCount) {
        LocalDate day = at.toLocalDate().plusDays(1);
        var rows = reads.capacity(context, day, day.plusDays(1), guestCount);
        String result = add("getTomorrowCapacityCheck", day + " · " + guestCount + "인", rows);
        tomorrowGuestCounts.put(evidence.getLast().id(), guestCount);
        return result;
    }

    @Tool(description = "과거부터 가상 오늘까지 from, to(YYYY-MM-DD), 양 끝 포함 최대 31일 점유율과 취소율, 매출")
    public String getPeriodStatistics(String from, String to) {
        return add("getPeriodStatistics", "기간 통계", reads.statistics(context, date(from), date(to)));
    }

    @Tool(description = "질문에 명시된 reservationNo의 업무 단계, 가상 시각, 주체와 결과만 조회")
    public String getReservationProcessTrace(String reservationNo) {
        require(
                allowedReservation != null && allowedReservation.equals(reservationNo),
                "AI_TOOL_DENIED");
        return add("getReservationProcessTrace", "예약 처리 과정", reads.trace(context, reservationNo));
    }

    @Tool(description = "호텔 정책 검색. 한국어 키워드 query, version은 1, k는 1~3")
    public String searchHotelPolicies(String query, int version, int k) {
        var matches = policies.search(query, version, k);
        for (var m : matches) add("searchHotelPolicies", m.section() + " " + m.title(), m.text());
        if (matches.isEmpty()) return add("searchHotelPolicies", "일치하는 정책 없음", matches);
        return json.valueToTree(matches).toString();
    }

    void addPolicy(String no) {
        require(no.equals(allowedReservation), "AI_TOOL_DENIED");
        add("getReservationProcessTrace", "예약 당시 취소 조건", reads.policy(context, no));
    }

    private static final Pattern ARRIVAL =
            Pattern.compile("(?:(\\d{4})[년-]\\s*)?(\\d{1,2})[월-]\\s*(\\d{1,2})일?");
    private static final Pattern GUESTS = Pattern.compile("(\\d+)\\s*(?:인|명)");
    private static final Pattern NIGHTS = Pattern.compile("(\\d+)\\s*박");

    static OptionalInt tomorrowGuests(String question) {
        if (!question.contains("내일")
                || !(question.contains("만실")
                        || (question.contains("객실") && question.contains("가용")))
                || question.contains("정책")
                || ARRIVAL.matcher(question).find()) return OptionalInt.empty();
        var nights = NIGHTS.matcher(question);
        if (nights.find() && !nights.group(1).equals("1")) return OptionalInt.empty();
        var guests = GUESTS.matcher(question);
        if (!guests.find()) return OptionalInt.of(2);
        String count = guests.group(1);
        if (!count.matches("[1-4]") || guests.find()) return OptionalInt.empty();
        return OptionalInt.of(Integer.parseInt(count));
    }

    boolean citedTomorrow(List<String> cited, int guests) {
        return cited.stream().anyMatch(id -> tomorrowGuestCounts.getOrDefault(id, 0) == guests);
    }

    // Local fallback uses only server-selected methods and the same read-only snapshot.
    void localEvidence(String question, boolean rates) {
        reads.inSnapshot(
                context,
                now -> {
                    at = now;
                    LocalDate today = at.toLocalDate();
                    var tomorrow = tomorrowGuests(question);
                    if (allowedReservation != null) {
                        getReservationProcessTrace(allowedReservation);
                    } else if (question.contains("청소") && question.contains("지연")) {
                        getCleaningBottleneckAnalysis();
                    } else if (question.contains("퇴실")
                            && (question.contains("지났") || question.contains("지연"))) {
                        getOverdueCheckouts();
                    } else if (question.contains("어제")
                            && AiDialogue.revenue(question) == AiDialogue.Intent.REVENUE_PERIOD) {
                        String yesterday = today.minusDays(1).toString();
                        getPeriodStatistics(yesterday, yesterday);
                    } else if (question.contains("일주일")
                            && (question.contains("점유율")
                                    || AiDialogue.revenue(question)
                                            == AiDialogue.Intent.REVENUE_PERIOD)) {
                        getPeriodStatistics(today.minusDays(6).toString(), today.toString());
                    } else if (tomorrow.isPresent() && !question.contains("현재")) {
                        getTomorrowCapacityCheck(tomorrow.getAsInt());
                    } else if (rates || question.contains("바로 입실")) {
                        var guests = GUESTS.matcher(question);
                        var nights = NIGHTS.matcher(question);
                        var date = ARRIVAL.matcher(question);
                        try {
                            int n = guests.find() ? Integer.parseInt(guests.group(1)) : 2;
                            int length = nights.find() ? Integer.parseInt(nights.group(1)) : 1;
                            LocalDate start = today;
                            if (date.find()) {
                                start =
                                        LocalDate.of(
                                                date.group(1) == null
                                                        ? today.getYear()
                                                        : Integer.parseInt(date.group(1)),
                                                Integer.parseInt(date.group(2)),
                                                Integer.parseInt(date.group(3)));
                                if (date.group(1) == null && start.isBefore(today))
                                    start = start.plusYears(1);
                                if (date.find()) return;
                            } else if (question.contains("내일") && !question.contains("현재"))
                                start = today.plusDays(1);
                            if (n < 1
                                    || n > 4
                                    || length < 1
                                    || length > 31
                                    || start.isBefore(today)
                                    || start.isAfter(today.plusYears(1))) return;
                            getRoomAvailability(
                                    start.toString(), start.plusDays(length).toString(), n);
                            if (question.contains("내일") && start.equals(today))
                                getTomorrowCapacityCheck(n);
                        } catch (DateTimeException | NumberFormatException invalid) {
                            // Malformed or ambiguous dates do not yield a quote.
                        }
                    }
                });
    }

    private static LocalDate date(String value) {
        require(value != null && value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"), "AI_TOOL_ARGUMENT");
        return LocalDate.parse(value);
    }
}
