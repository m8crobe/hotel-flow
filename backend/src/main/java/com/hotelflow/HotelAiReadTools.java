package com.hotelflow;

import static com.hotelflow.AiAnalysisResponse.Source;
import static com.hotelflow.Problem.require;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;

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
                    "getRoomStatus",
                    "getHotelOperations",
                    "searchReservations",
                    "findFirstAvailableStay",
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
    private String singleResult;
    private RevenueComparison.Window lastPeriod;

    String singleResult() {
        return singleResult;
    }

    private final Set<Integer> tomorrowGuestCounts = new HashSet<>();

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

    java.time.LocalDateTime virtualAt() {
        return at;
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

    @Tool(description = "현재 점유율, 1인 1박 즉시 입실 가능 수, 입퇴실, 오늘·이번 달 객실 매출, 누적 결제·환불·객실 매출(원)과 청소 현황")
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

    @Tool(
            description =
                    "호텔 전체 업무 조회. view는 STAYS(오늘·미래 확정 예약 및 투숙, 미배정 호실은 null), STAFF(직원),"
                        + " CLEANING(청소 대기열), ALERTS(경보), PAYMENTS(일별 주체·유형별 결제와 환불), EVENTS(최근 사건"
                        + " 20건). day는 TODAY 또는 YYYY-MM-DD. 직원·청소·경보는 TODAY만. room은 전체 0 또는 호실 번호,"
                        + " EVENTS와 FORECAST(오늘·미래 숙박일의 미마감 예약액)는 0만.")
    public String getHotelOperations(String view, String day, int room) {
        var target = day.equals("TODAY") ? at.toLocalDate() : date(day);
        var rows = reads.operations(context, view, target, room);
        var label =
                switch (view) {
                    case "STAYS" -> "예약 및 투숙";
                    case "STAFF" -> "가상 직원";
                    case "CLEANING" -> "청소 작업";
                    case "ALERTS" -> "운영 경보";
                    case "FORECAST" -> "미마감 예약액";
                    case "PAYMENTS" -> "결제 및 환불";
                    default -> "최근 사건";
                };
        return add(
                "getHotelOperations",
                target + " " + label + (room == 0 ? "" : " " + room + "호"),
                rows);
    }

    @Tool(
            description =
                    """
                    예약 검색. actor는 ALL/USER(직접 생성)/VIRTUAL_GUEST, product는 한글 상품명 또는 ALL,
                    status는 ALL/CONFIRMED/CHECKED_IN/COMPLETED/CANCELLED/NO_SHOW.
                    by는 ARRIVAL(입실일)/DEPARTURE(퇴실일)/BOOKED(예약일)/STAY(숙박일)/ALL(기간 무관).
                    from,to는 YYYY-MM-DD 양끝 포함 최대 366일, by=ALL이면 둘 다 ALL.
                    matches는 전체 건수, 최신 10건을 반환한다. 호실 미정과 미래 예약도 포함한다.\
                    """)
    public String searchReservations(
            String actor, String product, String status, String by, String from, String to) {
        boolean all = "ALL".equals(by);
        require(!all || ("ALL".equals(from) && "ALL".equals(to)), "AI_TOOL_ARGUMENT");
        var results =
                reads.search(
                        context,
                        actor,
                        product,
                        status,
                        by,
                        all ? at.toLocalDate() : date(from),
                        all ? at.toLocalDate() : date(to));
        singleResult = results.size() == 1 ? results.getFirst().reservationNo() : null;
        return add("searchReservations", "예약 검색 · " + by + " " + from + " ~ " + to, results);
    }

    @Tool(description = "현재 모든 호실의 번호, 상품명, 점유, 청소, 시설, 판매 상태, 1인 1박 즉시 입실 여부. CLEAN은 투숙 중에도 가능하다.")
    public String getRoomStatus() {
        return add("getRoomStatus", "호실별 현재 상태", reads.roomStatus(context));
    }

    @Tool(
            description =
                    "상품 코드 product와 가장 이른 입실 희망일 from(YYYY-MM-DD), 인원 guestCount(1~4), 숙박"
                        + " nights(1~31)에 맞춰 1년 내 첫 예약 가능일과 총액을 찾는다. 상품 코드는 getRoomAvailability로"
                        + " 확인한다.")
    public String findFirstAvailableStay(String product, String from, int guestCount, int nights) {
        var rows = reads.firstStay(context, product, date(from), guestCount, nights);
        return add("findFirstAvailableStay", product + " 첫 예약 가능일", rows);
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
        tomorrowGuestCounts.add(guestCount);
        return result;
    }

    @Tool(
            description =
                    "기간 통계 from,to(YYYY-MM-DD) 양 끝 포함 최대 366일, 가상 오늘까지. 숙박일 객실 매출·거래일 수납·위약금과 부가요금·예약·취소·노쇼·점유율, 일 객실 매출"
                        + " 최고/최저일(동률은 첫날), 일평균·월별 비중. 연속 이틀은 한 번, 그 외 두 기간은 각각 조회하면 증감액·증감률·합계 제공")
    public String getPeriodStatistics(String from, String to) {
        var report = reads.statistics(context, date(from), date(to));
        ObjectNode data = json.valueToTree(report);
        var current = RevenueComparison.Window.complete(report);
        var comparison = RevenueComparison.compare(lastPeriod, current);
        if (comparison != null) data.set("periodComparison", json.valueToTree(comparison));
        lastPeriod = current;
        return add("getPeriodStatistics", "기간 통계", data);
    }

    @Tool(description = "질문에 명시된 reservationNo의 업무 단계, 가상 시각, 주체와 결과만 조회")
    public String getReservationProcessTrace(String reservationNo) {
        require(
                allowedReservation != null && allowedReservation.equals(reservationNo),
                "AI_TOOL_DENIED");
        return includeTrace(reads.trace(context, reservationNo));
    }

    String includeTrace(List<AiMapper.TraceStep> steps) {
        return add("getReservationProcessTrace", "예약 처리 과정", steps);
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

    boolean checkedTomorrow(int guests) {
        return tomorrowGuestCounts.contains(guests);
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
                        AiRoomQuestion.stay(question, today)
                                .ifPresent(
                                        stay -> {
                                            getRoomAvailability(
                                                    stay.arrival().toString(),
                                                    stay.departure().toString(),
                                                    stay.guests());
                                            if (question.contains("내일")
                                                    && stay.arrival().equals(today))
                                                getTomorrowCapacityCheck(stay.guests());
                                        });
                    }
                });
    }

    private static LocalDate date(String value) {
        require(value != null && value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"), "AI_TOOL_ARGUMENT");
        return LocalDate.parse(value);
    }
}
