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
    private static final Pattern SALES = Pattern.compile("매출|매상|판매액|수익|얼마벌|얼마나벌");
    private static final Pattern ROOM = Pattern.compile("(?<![0-9])([1-9][0-9]{2,3})\\s*호");
    private static final Pattern ANALYSIS = Pattern.compile("분석|개선|문제점|위험|리스크|대책|조치|해결|방안|추천|원인");
    private static final Pattern STANDARD_RATE =
            Pattern.compile(
                    "(?i)(?:(?:오늘|현재))?(?:스탠다드|스탠더드|standard)(더블|트윈)?(?:객실|룸)?"
                            + "(?:은|는)?(?:가격|요금|금액)?(?:은|이)?"
                            + "(?:얼마야|얼마예요|얼마인가요|얼마|알려줘요?|알려주세요|어떻게돼)[?!.]*");

    private AiDialogue() {}

    static String compact(String question) {
        return Normalizer.normalize(question, Normalizer.Form.NFKC)
                .replaceAll("[\\p{Z}\\s]+", "")
                .replaceAll("[?!.~。]+$", "");
    }

    enum Lookup {
        REVENUE,
        REVENUE_REASON,
        VACANCY,
        OCCUPANCY
    }

    // Positive matches only. Anything more complex is a normal conversation, not a denial.
    static Lookup lookup(String question) {
        String q = compact(question).replaceFirst("^(?:내|우리|현재|저희|이)?호텔(?:의)?", "");
        if (q.matches(
                "(?:현재|지금|오늘|이번달|금월|누적|총)?(?:순)?(?:매출액?|매상|판매액|수익)(?:이|은|을)?(?:오늘|이번달|누적)?(?:얼마(?:야|지|냐고|인가요|예요|에요)?|알려줘|알려주세요|보여줘)?"))
            return Lookup.REVENUE;
        if (q.matches("매출(?:오늘|이번달|누적)은")) return Lookup.REVENUE;
        if (q.matches("매출(?:오늘|이번달|누적)?왜요?")) return Lookup.REVENUE_REASON;
        if (q.matches("(?:현재|지금|오늘)?(?:빈방|빈객실|공실)(?:이|은)?(?:몇개|몇실|몇방|얼마나)(?:야|이야|있어|남았어|있나요)?"))
            return Lookup.VACANCY;
        if (q.matches("(?:현재|지금)?(?:객실)?점유율(?:은|이)?(?:얼마야|몇퍼센트야|알려줘)?")) return Lookup.OCCUPANCY;
        return null;
    }

    static List<AiMapper.Turn> context(List<AiMapper.Turn> history) {
        // A greeting or feedback is transparent. Never revive a topic across an explicit denial.
        var recent = new ArrayList<AiMapper.Turn>();
        for (var turn : history.reversed()) {
            String reason = turn.response().at("/metadata/reason").asText();
            if (AiScope.isSmallTalk(reason)) continue;
            if (Set.of("OUT_OF_SCOPE", "UNSUPPORTED", "INPUT_BLOCKED").contains(reason)) break;
            recent.addFirst(turn);
        }
        return recent;
    }

    record Query(String text, List<AiMapper.Turn> history, Lookup lookup, StandardRoom room) {
        static Query prepare(String input, List<AiMapper.Turn> history, boolean frozen) {
            if (frozen) return new Query(input, List.of(), null, null);
            String resolved = resolve(input, history);
            return new Query(
                    resolved, history, AiDialogue.lookup(resolved), standardRate(resolved));
        }

        boolean local() {
            return lookup != null || room != null;
        }
    }

    enum StandardRoom {
        ALL,
        DOUBLE,
        TWIN;

        boolean includes(Hotel.Product product) {
            return product.grade().equals("STD")
                    && switch (this) {
                        case ALL -> true;
                        case DOUBLE -> product.roomType().equals("D");
                        case TWIN -> product.roomType().equals("T");
                    };
        }
    }

    static StandardRoom standardRate(String question) {
        var match = STANDARD_RATE.matcher(compact(question));
        if (!match.matches()) return null;
        return switch (match.group(1)) {
            case "더블" -> StandardRoom.DOUBLE;
            case "트윈" -> StandardRoom.TWIN;
            case null -> StandardRoom.ALL;
            default -> throw new IllegalStateException("Invalid standard room type");
        };
    }

    static String standardRateAnswer(AiReadService.StandardQuote quote) {
        if (quote.offers().isEmpty()) return "현재 조회할 수 있는 스탠다드 객실 요금이 없습니다.";
        var prices =
                quote.offers().stream()
                        .map(offer -> offer.name() + " " + won(offer.priceKrw()))
                        .collect(Collectors.joining(", "));
        return quote.virtualAt().toLocalDate() + " 입실, 2인 1박 기준 " + prices + "입니다.";
    }

    record HistoryItem(List<String> topics, List<String> tools, boolean analysis, String subject) {}

    static HistoryItem historyItem(AiMapper.Turn turn) {
        var tools = new ArrayList<String>();
        for (var source : turn.response().path("sources")) tools.add(source.path("tool").asText());
        String reason = turn.response().at("/metadata/reason").asText();
        String subject =
                switch (reason) {
                    case "HOTEL_NAME" -> "호텔명";
                    case "HOTEL_AGE", "WHY_UNKNOWN" -> "개업일 미등록";
                    case "ROOM_QUOTE" -> "스탠다드 2인 1박";
                    case "REVENUE", "REVENUE_REASON" -> "순매출";
                    default -> "";
                };
        return new HistoryItem(
                AiSafety.topics(turn.question()), tools, analysis(turn.question()), subject);
    }

    static String resolve(String question, List<AiMapper.Turn> history) {
        String compact = compact(question);
        if (SALES.matcher(compact).find() || !FOLLOW_UP.matcher(compact).matches()) return question;
        String period = "";
        for (var turn : history.reversed()) {
            if (turn.response().at("/metadata/reason").asText().equals("ROOM_QUOTE")
                    && compact.matches("(?:그럼)?얼마(?:야|냐고)?")) {
                var previous = standardRate(turn.question());
                if (previous == null) {
                    var rows = turn.response().at("/sources/0/data");
                    if (rows.size() == 1)
                        return rows.get(0).path("product").asText().equals("STD-D")
                                ? "스탠다드 더블 얼마야"
                                : "스탠다드 트윈 얼마야";
                    return "스탠다드 얼마야";
                }
                return turn.question();
            }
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
            String context = String.join(" ", AiSafety.topics(turn.question()));
            var room = ROOM.matcher(turn.question());
            if (room.find()) context += " " + room.group(1) + "호";
            else if (compact.contains("그객실") || compact.contains("그방")) {
                var numbers = new HashSet<Integer>();
                for (var source : turn.response().path("sources")) {
                    var data = source.path("data");
                    var rows = data.isArray() ? data : data.path("preparation");
                    for (var row : rows)
                        if (row.path("room").isInt()) numbers.add(row.path("room").asInt());
                }
                if (numbers.size() == 1) context += " " + numbers.iterator().next() + "호";
            }
            return (context + " " + question).strip();
        }
        return question;
    }

    static boolean analysis(String q) {
        return ANALYSIS.matcher(q).find();
    }

    static Intent revenue(String q) {
        String compact = compact(q);
        if (!SALES.matcher(compact).find()) return Intent.GENERAL;
        if (compact.matches(".*(어제|지난|최근|일주일|이번주|전월|[0-9]+[월일]|[0-9]{4}-).*"))
            return Intent.REVENUE_PERIOD;
        if (compact.contains("이번달") || compact.contains("금월") || compact.contains("이달"))
            return Intent.REVENUE_MONTH;
        if (compact.contains("오늘") || compact.contains("금일")) return Intent.REVENUE_TODAY;
        return Intent.REVENUE_TOTAL;
    }

    static String amount(AiReadService.Snapshot base, Intent intent, List<Source> sources) {
        var sales = base.overview().sales();
        String stamp = CLOCK.format(base.virtualAt()) + " 기준 ";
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
                                            CLOCK.format(s.virtualAt())
                                                    + " 기준 "
                                                    + s.data().path("from").asText()
                                                    + " ~ "
                                                    + s.data().path("to").asText()
                                                    + " 순매출은 "
                                                    + won(s.data().path("revenue").asLong())
                                                    + "입니다.")
                            .findFirst()
                            .orElse("조회할 시작일과 종료일을 31일 이내의 범위로 알려 주세요.");
            default -> throw new IllegalArgumentException("Expected a revenue intent");
        };
    }

    private static String won(long amount) {
        return String.format(Locale.KOREA, "%,d원", amount);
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
                                                                row.path("product").asText()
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
