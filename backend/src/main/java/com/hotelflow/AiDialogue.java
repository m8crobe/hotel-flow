package com.hotelflow;

import static com.hotelflow.AiAnalysisResponse.Source;

import java.text.Normalizer;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Only server-selected context can be carried from one turn into another. */
final class AiDialogue {
    enum Intent {
        GENERAL,
        OUT_OF_SCOPE,
        REVENUE_TOTAL,
        REVENUE_TODAY,
        REVENUE_MONTH,
        REVENUE_PERIOD
    }

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Pattern FOLLOW_UP =
            Pattern.compile(
                    "^(?:그럼|그러면|그래서|아니)?(?:얼마.*|이번달.*|오늘은.*|어제는.*|누적은.*|그객실.*|그방.*|왜(?:그래|그런|지연|늦|줄|늘|떨어|올|높|낮|그렇|이래|그랬|그럴|요|[?？]).*|왜|원인은.*|더자세히.*|다시알려.*|금액만.*|몇개.*|몇실.*|그건.*)$");
    private static final Pattern DATE_FOLLOW =
            Pattern.compile(
                    "(?:그럼|그러면)?(어제|오늘|내일|이번달|지난달|저번달|전월|올해|작년|누적)(?:은|는|도)?(?:요|얼마야|알려줘)?");
    private static final Pattern SALES = Pattern.compile("매출|매상|판매액|수익|얼마벌|얼마나벌");
    private static final Pattern ANALYSIS = Pattern.compile("분석|개선|문제점|위험|리스크|대책|조치|해결|방안|추천|원인");

    private AiDialogue() {}

    static String compact(String question) {
        return Normalizer.normalize(question, Normalizer.Form.NFKC)
                .replaceAll("[\\p{Z}\\s]+", "")
                .replaceAll("[?!.~。]+$", "");
    }

    // No actor is implied by the chat session. Unqualified questions cover the whole hotel.
    static Hotel.Actor bookingActor(String text) {
        String q = compact(text);
        if (q.matches(".*(?:가상고객|가상투숙객|가상손님|자동생성).*")) return Hotel.Actor.VIRTUAL_GUEST;
        if (q.matches(".*(?:내가|내예약|나의예약|직접만든|사용자|체험자).*")) return Hotel.Actor.USER;
        return null;
    }

    static boolean latestBooking(String text) {
        String q = compact(text);
        return q.contains("예약") && q.matches(".*(?:방금|가장최근|마지막|최신).*");
    }

    enum Lookup {
        REVENUE,
        REVENUE_REASON,
        VACANCY,
        OCCUPANCY,
        OCCUPANCY_EXPLANATION,
        OCCUPANCY_CALCULATION,
        VIRTUAL_TIME,
        FUTURE_REVENUE,
        ROOM_COUNT
    }

    // Positive matches only. Anything more complex is a normal conversation, not a denial.
    static Lookup lookup(String question) {
        String q = compact(question).replaceFirst("^(?:내|우리|현재|저희|이)?호텔(?:의)?", "");
        if (q.matches(
                "(?:현재|지금|오늘|이번달|금월|누적|총)?(?:순)?(?:매출액?|매상|판매액|수익)(?:이|은|을)?(?:오늘|이번달|누적)?(?:얼마(?:야|지|냐고|인가요|예요|에요)?|알려줘|알려주세요|보여줘)?"))
            return Lookup.REVENUE;
        if (q.matches("(?:지금|현재|가상)?(?:몇시|시간|시각|날짜|며칠)(?:야|예요|인가요|지|이야|알려줘)?"))
            return Lookup.VIRTUAL_TIME;
        if (q.matches("내일(?:의)?(?:순)?매출액?(?:이|은)?(?:얼마야|얼마지|알려줘)?")) return Lookup.FUTURE_REVENUE;
        if (q.matches("(?:객실)?점유율(?:계산법|계산방법|어떻게계산해)")) return Lookup.OCCUPANCY_CALCULATION;
        if (q.matches("(?:객실)?점유율(?:이|은|의|이란)?(?:뭐야|뭔데|뭐예요|무슨뜻이야|뜻|정의|설명해줘)"))
            return Lookup.OCCUPANCY_EXPLANATION;
        if (q.matches("매출(?:오늘|이번달|누적)은")) return Lookup.REVENUE;
        if (q.matches("매출(?:오늘|이번달|누적)?왜요?")) return Lookup.REVENUE_REASON;
        if (q.matches("(?:현재|지금|오늘)?(?:빈방|빈객실|공실)(?:이|은)?(?:몇개|몇실|몇방|얼마나)(?:야|이야|있어|남았어|있나요)?"))
            return Lookup.VACANCY;
        if (q.matches(
                "(?:그럼|그러면)?(?:현재|지금)?(?:총|전체)?(?:객실|방)(?:수|은|이|은총|이총)?(?:몇개|몇실)(?:야|이야|있어|있나요)?"))
            return Lookup.ROOM_COUNT;
        if (q.matches("(?:현재|지금)?(?:객실)?점유율(?:은|이)?(?:얼마야|몇퍼센트야|알려줘)?")) return Lookup.OCCUPANCY;
        return null;
    }

    static List<AiMapper.Turn> context(List<AiMapper.Turn> history) {
        // A greeting or feedback is transparent. Never revive a topic across an explicit denial.
        var recent = new ArrayList<AiMapper.Turn>();
        for (var turn : history.reversed()) {
            String reason = turn.response().at("/metadata/reason").asText();
            if (AiScope.isSmallTalk(reason)) continue;
            // An unanswered date-only follow-up from a disconnected model did not change the
            // subject.
            if (reason.equals("UNAVAILABLE")
                    && DATE_FOLLOW.matcher(compact(turn.question())).matches()) continue;
            if (Set.of("OUT_OF_SCOPE", "UNSUPPORTED", "INPUT_BLOCKED").contains(reason)) break;
            recent.addFirst(turn);
        }
        return recent;
    }

    record Query(
            String input,
            String text,
            List<AiMapper.Turn> history,
            Lookup lookup,
            AiRoomQuestion room) {
        static Query prepare(String input, List<AiMapper.Turn> history, boolean frozen) {
            if (frozen) return new Query(input, input, List.of(), null, null);
            String resolved = resolve(input, history);
            var lookup = AiDialogue.lookup(resolved);
            return new Query(
                    input,
                    resolved,
                    history,
                    lookup,
                    lookup == null ? AiRoomQuestion.parse(input, history) : null);
        }

        boolean local() {
            return lookup != null || (room != null && room.factual());
        }
    }

    record HistoryItem(
            List<String> topics,
            List<String> tools,
            boolean analysis,
            String subject,
            Hotel.Actor actor,
            Map<String, Object> references) {}

    static HistoryItem historyItem(AiMapper.Turn turn) {
        var tools = new ArrayList<String>();
        for (var source : turn.response().path("sources")) tools.add(source.path("tool").asText());
        return new HistoryItem(
                AiSafety.topics(turn.question()),
                tools,
                analysis(turn.question()),
                subject(turn),
                bookingActor(turn.question()),
                references(turn));
    }

    private static String subject(AiMapper.Turn turn) {
        String reason = turn.response().at("/metadata/reason").asText();
        return switch (reason) {
            case "HOTEL_NAME" -> "호텔명";
            case "HOTEL_LOCATION" -> "위치 미등록";
            case "HOTEL_AGE", "WHY_UNKNOWN" -> "개업일 미등록";
            case "ROOM_QUOTE" -> "객실 상품별 요금";
            case "ROOM_NEXT" -> "첫 예약 가능일";
            case "ROOM_STATUS" -> "객실 상태";
            case "REVENUE", "REVENUE_REASON", "FUTURE_REVENUE" -> "순매출";
            case "PERIOD_STATISTICS", "NO_STATISTICS" ->
                    turn.response()
                            .at("/sources/0/data/metric")
                            .asText(SALES.matcher(compact(turn.question())).find() ? "순매출" : "");
            case "OCCUPANCY", "OCCUPANCY_EXPLANATION", "OCCUPANCY_CALCULATION" -> "객실 점유율";
            case "ROOM_COUNT" -> "전체 객실 수";
            case "VACANCY" -> "공실";
            case "VIRTUAL_TIME" -> "가상 시각";
            default -> "";
        };
    }

    // Keep only validated hotel references. Earlier prose and reservation identifiers
    // never become input to a free call. New figures must come from live reads.
    static Map<String, Object> focus(List<AiMapper.Turn> history) {
        if (history.isEmpty()) return Map.of();
        var last = history.getLast();
        var refs = references(last);
        if (refs.isEmpty()) return refs;
        String subject = subject(last);
        if (!subject.isEmpty()) refs.put("subject", subject);
        var keywords = AiSafety.topics(last.question());
        if (!keywords.isEmpty()) refs.put("topics", keywords);
        return refs;
    }

    private static Map<String, Object> references(AiMapper.Turn turn) {
        var response = turn.response();
        String answer = response.path("answer").asText();
        Set<Integer> rooms = new LinkedHashSet<>();
        Set<String> products = new LinkedHashSet<>();
        Set<String> topics = new LinkedHashSet<>();
        for (var source : response.path("sources")) {
            String tool = source.path("tool").asText();
            topics.add(tool);
            if (tool.equals("getPeriodStatistics"))
                topics.add(
                        source.at("/data/from").asText() + " ~ " + source.at("/data/to").asText());
            if (Set.of(
                            "searchReservations",
                            "getHotelOperations",
                            "getRoomAvailability",
                            "getTomorrowCapacityCheck",
                            "findFirstAvailableStay")
                    .contains(tool)) topics.add(source.path("section").asText());
            for (var room : source.path("data").findValues("room")) {
                if (room.isInt() && answer.contains(room.asText() + "호")) rooms.add(room.asInt());
            }
            for (var name : source.path("data").findValuesAsText("name"))
                if (!name.isBlank() && answer.contains(name)) products.add(name);
        }
        String reason = response.at("/metadata/reason").asText();
        if (reason.startsWith("HOTEL_")
                || reason.equals("WHY_UNKNOWN")
                || reason.equals("WHY_NAME")) topics.add(reason);
        if (topics.isEmpty()) return Map.of();
        var refs = new LinkedHashMap<String, Object>();
        refs.put("lastRead", topics);
        refs.put("asOf", response.at("/metadata/virtualAt").asText());
        var date = AiStatistics.referenceDate(turn);
        if (date != null) refs.put("selectedDate", date);
        if (!rooms.isEmpty()) refs.put("rooms", rooms);
        if (!products.isEmpty()) refs.put("products", products);
        return refs;
    }

    static String resolve(String question, List<AiMapper.Turn> history) {
        String compact = compact(question);
        if (!history.isEmpty()) {
            String subject = subject(history.getLast());
            if (subject.equals("객실 점유율") && compact.matches("(?:그게|그건)?무슨뜻(?:이지|이야|이에요)?|쉽게설명해줘"))
                return "점유율 계산법";
            var date = DATE_FOLLOW.matcher(compact);
            if (date.matches() && subject.equals("순매출")) return date.group(1) + " 매출";
        }
        if (SALES.matcher(compact).find() || !FOLLOW_UP.matcher(compact).matches()) return question;
        // A prior period may refer to a selected day or a peak, not cumulative sales.
        if (!history.isEmpty()
                && AiStatistics.source(history.getLast()) != null
                && compact.startsWith("왜")) return question;
        String period = "";
        for (var turn : history.reversed()) {
            String prior = turn.question().replaceAll("\\s+", "");
            if (period.isEmpty()) {
                if (prior.contains("이번달") || prior.contains("금월") || prior.contains("이달"))
                    period = "이번 달";
                else if (prior.contains("오늘") || prior.contains("금일")) period = "오늘";
                else if (prior.contains("누적")) period = "누적";
                else if (prior.contains("어제")) period = "어제";
                else if (prior.contains("일주일")) period = "최근 일주일";
            }
            if (SALES.matcher(prior).find()) {
                if (compact.matches(".*(객실|그방|지연|청소|점유율|예약|요금|가격|취소율).*")) return question;
                if (compact.matches(".*(오늘|이번달|누적|어제).*")) period = "";
                return ("매출 " + period + " " + question).strip();
            }
            if (FOLLOW_UP.matcher(prior).matches()
                    && AiSafety.topics(prior).stream()
                            .noneMatch(
                                    t ->
                                            Set.of("객실", "예약", "청소", "지연", "점유율", "가격", "요금")
                                                    .contains(t))) continue;
            // Arbitrary follow-ups stay intact. The model receives structured references
            // separately.
            return question;
        }
        return question;
    }

    static boolean analysis(String q) {
        return ANALYSIS.matcher(q).find();
    }

    static Intent revenue(String q) {
        String compact = compact(q);
        if (!SALES.matcher(compact).find()) return Intent.GENERAL;
        if (compact.matches(".*(내일|모레|다음주|다음달|내년|예상|예측|전망).*")) return Intent.GENERAL;
        if (compact.matches(".*(어제|지난|최근|일주일|이번주|전월|저번달|올해|작년|월별|그날|그기간|[0-9]+[월일년]|[0-9]{4}-).*"))
            return Intent.REVENUE_PERIOD;
        if (compact.contains("이번달") || compact.contains("금월") || compact.contains("이달"))
            return Intent.REVENUE_MONTH;
        if (compact.contains("오늘") || compact.contains("금일")) return Intent.REVENUE_TODAY;
        return Intent.REVENUE_TOTAL;
    }

    static String amount(AiReadService.Snapshot base, Intent intent, List<Source> sources) {
        var sales = base.overview().sales();
        String stamp = CLOCK.format(base.virtualAt()) + " 기준 ";
        var coverage = base.overview().coverage();
        boolean includesHistory = coverage.from().isBefore(coverage.detailFrom());
        if (includesHistory
                && (intent == Intent.REVENUE_TOTAL
                        || intent == Intent.REVENUE_MONTH
                                && coverage.detailFrom()
                                        .isAfter(base.virtualAt().toLocalDate().withDayOfMonth(1))))
            stamp += "초기 가상 통계를 포함한 ";
        return switch (intent) {
            case REVENUE_TODAY -> stamp + "오늘 순매출은 " + won(sales.todayNetRevenueKrw()) + "입니다.";
            case REVENUE_MONTH -> stamp + "이번 달 순매출은 " + won(sales.monthNetRevenueKrw()) + "입니다.";
            case REVENUE_TOTAL ->
                    stamp
                            + "누적 순매출은 "
                            + won(sales.totalNetRevenueKrw())
                            + "(결제 "
                            + won(sales.totalGrossRevenueKrw())
                            + " / 환불 "
                            + won(sales.totalRefundKrw())
                            + ")입니다.";
            case REVENUE_PERIOD ->
                    sources.stream()
                            .filter(s -> s.tool().equals("getPeriodStatistics"))
                            .map(
                                    s ->
                                            !s.data().hasNonNull("revenue")
                                                    ? "요청하신 기간의 운영 통계가 없습니다. 통계 시작일은 "
                                                            + s.data().at("/coverage/from").asText()
                                                            + "입니다."
                                                    : CLOCK.format(s.virtualAt())
                                                            + " 기준 "
                                                            + s.data().path("from").asText()
                                                            + " ~ "
                                                            + s.data().path("to").asText()
                                                            + " 순매출은 "
                                                            + won(s.data().path("revenue").asLong())
                                                            + "입니다.")
                            .findFirst()
                            .orElse("조회할 시작일과 종료일을 366일 이내의 범위로 알려 주세요.");
            default -> throw new IllegalArgumentException("Expected a revenue intent");
        };
    }

    static String won(long amount) {
        return String.format(Locale.KOREA, "%,d원", amount);
    }

    static String lookupAnswer(
            Lookup lookup, String question, AiReadService.Snapshot base, List<Source> sources) {
        var metrics = base.overview().metrics();
        return switch (lookup) {
            case ROOM_COUNT -> "현재 객실은 총 " + metrics.rooms() + "실입니다.";
            case VIRTUAL_TIME -> "현재 호텔의 가상 시각은 " + CLOCK.format(base.virtualAt()) + "입니다.";
            case FUTURE_REVENUE ->
                    "내일("
                            + base.virtualAt().toLocalDate().plusDays(1)
                            + ") 순매출은 아직 확정되지 않았어요. 매출은 실제 결제·환불이 발생한 가상 날짜에 집계합니다.";
            case OCCUPANCY_CALCULATION ->
                    String.format(
                            Locale.KOREA,
                            "투숙 중인 %d실을 전체 %d실로 나누고 100을 곱하면 점유율이 %.1f%%가 돼요. 지금 비어 있는 방은 %d실이에요.",
                            metrics.occupied(),
                            metrics.rooms(),
                            metrics.occupancyRate() * 100,
                            metrics.rooms() - metrics.occupied());
            case OCCUPANCY_EXPLANATION ->
                    String.format(
                            Locale.KOREA,
                            "점유율은 전체 객실 중 손님이 투숙 중인 객실의 비율이에요. 지금은 %d실 중 %d실을 사용 중이라 %.1f%%예요.",
                            metrics.rooms(),
                            metrics.occupied(),
                            metrics.occupancyRate() * 100);
            case REVENUE_REASON ->
                    direct(question, base, sources, "")
                            + " 순매출은 해당 기간의 결제와 추가 결제를 합한 뒤 환불액을 뺀 금액입니다.";
            default -> direct(question, base, sources, "");
        };
    }

    static String direct(
            String question, AiReadService.Snapshot base, List<Source> sources, String answer) {
        Intent intent = revenue(question);
        if (intent != Intent.GENERAL) {
            String amount = amount(base, intent, sources);
            if (analysis(question) || question.contains("왜")) {
                if (answer.contains("알 수 없")) return answer;
                if (!answer.isBlank()) return amount + " " + answer;
            }
            return amount;
        }
        if (analysis(question) || question.contains("왜")) return answer;
        var overview = base.overview();
        var metrics = overview.metrics();
        if (compact(question).matches(".*(빈방|공실|빈객실).*") && !question.contains("내일"))
            return "현재 빈 객실은 "
                    + (metrics.rooms() - metrics.occupied())
                    + "실이고, 1인 1박 기준 즉시 입실 가능한 객실은 "
                    + overview.readyNow()
                    + "실입니다.";
        if (sources.size() == 1 && compact(question).contains("점유율"))
            return String.format(
                    Locale.KOREA,
                    "현재 점유율은 %.1f%%(%d/%d실)입니다.",
                    metrics.occupancyRate() * 100,
                    metrics.occupied(),
                    metrics.rooms());
        var facts = new ArrayList<String>();
        for (Source s : sources) {
            var data = s.data();
            switch (s.tool()) {
                case "getRoomAvailability", "getTomorrowCapacityCheck" -> {
                    boolean walkIn =
                            question.matches("(?s).*(즉시|바로|현장).*")
                                    && s.tool().equals("getRoomAvailability");
                    String key = walkIn ? "readyNow" : "available";
                    long total = data.valueStream().mapToLong(row -> row.path(key).asLong()).sum();
                    String text = s.section() + (walkIn ? " 즉시 입실 가능 " : " 예약 가능 ") + total + "실";
                    if (question.matches("(?s).*(가격|요금|금액|얼마).*"))
                        text +=
                                " ("
                                        + data.valueStream()
                                                .map(
                                                        row ->
                                                                row.path("name").asText()
                                                                        + " "
                                                                        + won(
                                                                                row.path("priceKrw")
                                                                                        .asLong()))
                                                .collect(Collectors.joining(", "))
                                        + ")";
                    facts.add(text);
                }
                case "getOverdueCheckouts" -> {
                    if (data.isEmpty()) return "현재 퇴실이 지연된 객실은 없습니다.";
                    facts.add(
                            "현재 퇴실이 지연된 객실은 "
                                    + data.valueStream()
                                            .map(r -> r.path("room").asInt() + "호")
                                            .collect(Collectors.joining(", ")));
                }
                case "getPeriodStatistics" ->
                        facts.add(
                                String.format(
                                        Locale.KOREA,
                                        "%s ~ %s 평균 점유율 %.1f%%, 취소율 %.1f%%",
                                        data.path("from").asText(),
                                        data.path("to").asText(),
                                        data.path("averageOccupancy").asDouble() * 100,
                                        data.path("cancellationRate").asDouble() * 100));
                case "getReservationProcessTrace" -> {
                    if (data.isArray() && !data.isEmpty())
                        return answer
                                + " 최근 단계는 "
                                + data.get(data.size() - 1).path("eventType").asText()
                                + "입니다.";
                }
            }
        }
        return facts.isEmpty() ? answer : String.join(" · ", facts) + "입니다.";
    }
}
