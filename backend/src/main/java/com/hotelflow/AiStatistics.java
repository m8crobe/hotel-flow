package com.hotelflow;

import static com.hotelflow.AiConversation.Period;
import static com.hotelflow.AiDialogue.won;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

/** Exact statistical lookups only. Leave open-ended questions to the read-only tools. */
final class AiStatistics {
    private AiStatistics() {}

    enum Measure {
        SALES("객실 매출"),
        RECEIPTS("거래일 순수납액"),
        PREVIOUS_DAY("전날 객실 매출 비교"),
        PREVIOUS_RECEIPTS("전날 순수납액 비교"),
        HIGHEST("최고 객실 매출일"),
        LOWEST("최저 객실 매출일"),
        MONTHLY("월별 객실 매출"),
        CANCELLATIONS("취소 건수"),
        BOOKINGS("예약 건수"),
        NO_SHOWS("노쇼 건수"),
        OCCUPANCY("평균 점유율");

        final String label;

        Measure(String label) {
            this.label = label;
        }
    }

    private static final Pattern PREVIOUS_DAY =
            Pattern.compile("(?:그럼|그날)?(?:전날|전일|이전날짜|하루전)(?:과|와|이랑|랑|하고)?(?:(?:순|객실)?매출|순?수납액?)?비교(?:해줘|해주세요|해볼래)?");

    private static final Pattern SIMPLE =
            Pattern.compile(
                    "(?:그럼|그러면)?(지난달|저번달|전월|이번달|올해|작년|지난1년|최근1년|최근365일|그기간|그날|어제)?(?:의)?"
                            + "(월별)?(?:순|객실)?(매출액?)?(?:이|가)?(?:가장|제일)?"
                            + "(높았던날|높은날|최고액?|많았던날|낮았던날|낮은날|최저액?|적었던날|취소건수|취소|예약건수|노쇼|점유율)?"
                            + "(?:은|는|이|가|을)?(?:언제야|언제였어|얼마야|몇건이야|알려줘|보여줘)?");

    static Period resolve(
            String q, LocalDate today, List<AiMapper.Turn> history, AiConversation.Screen screen) {
        if (!history.isEmpty() && PREVIOUS_DAY.matcher(q).matches()) {
            var last = history.getLast();
            var data = source(last);
            boolean cash = q.contains("수납") || (!q.contains("매출") && data != null
                    && data.path("metric").asText().contains("수납"));
            if (!cash && !q.contains("매출") && data != null
                    && !data.path("metric").asText().contains("매출")
                    && AiDialogue.revenue(last.question()) == AiDialogue.Intent.GENERAL) return null;
            LocalDate day = referenceDate(last);
            if (day == null || day.isAfter(today) || day.minusDays(1).getYear() < 1) return null;
            return new Period(day.minusDays(1), day, cash ? Measure.PREVIOUS_RECEIPTS : Measure.PREVIOUS_DAY);
        }
        var m = SIMPLE.matcher(q);
        if (!m.matches()) return null;
        String range = Objects.toString(m.group(1), "");
        String detail = Objects.toString(m.group(4), "");
        if (m.group(3) == null && detail.isEmpty()) return null;
        var metric =
                switch (detail) {
                    case "취소건수", "취소" -> Measure.CANCELLATIONS;
                    case "예약건수" -> Measure.BOOKINGS;
                    case "노쇼" -> Measure.NO_SHOWS;
                    case "점유율" -> Measure.OCCUPANCY;
                    case "" -> m.group(2) == null ? Measure.SALES : Measure.MONTHLY;
                    default -> detail.matches("(높|최고|많).*") ? Measure.HIGHEST : Measure.LOWEST;
                };
        boolean ranking = metric == Measure.HIGHEST || metric == Measure.LOWEST;
        if (m.group(2) != null && !detail.isEmpty()) return null;
        if (m.group(3) == null && !ranking && !range.equals("그날")) return null;
        if (m.group(3) != null && !ranking && !detail.isEmpty()) return null;
        if (range.isEmpty() && metric == Measure.SALES) return null;
        var previous = history.isEmpty() ? null : source(history.getLast());
        if (m.group(3) == null && ranking) {
            // A follow-up on a single day must not turn that day into a whole comparison.
            for (var turn : history.reversed()) {
                previous = source(turn);
                if (previous == null || !previous.has("revenue")) return null;
                if (!previous.path("from").equals(previous.path("to"))) break;
            }
            if (previous == null || previous.path("from").equals(previous.path("to"))) return null;
        }
        var month = today.withDayOfMonth(1);
        return switch (range) {
            case "지난달", "저번달", "전월" -> new Period(month.minusMonths(1), month.minusDays(1), metric);
            case "이번달" -> metric == Measure.SALES ? null : new Period(month, today, metric);
            case "어제" -> new Period(today.minusDays(1), today.minusDays(1), metric);
            case "작년" ->
                    new Period(
                            today.withDayOfYear(1).minusYears(1),
                            today.withDayOfYear(1).minusDays(1),
                            metric);
            case "올해" -> new Period(today.withDayOfYear(1), today, metric);
            case "지난1년", "최근1년", "최근365일" ->
                    new Period(
                            range.endsWith("365일") ? today.minusDays(365) : today.minusYears(1),
                            today.minusDays(1),
                            metric);
            case "그날" -> {
                LocalDate day = history.isEmpty() ? null : referenceDate(history.getLast());
                yield day == null ? null : new Period(day, day, metric);
            }
            default -> {
                if (previous != null && (range.equals("그기간") || m.group(3) == null))
                    yield new Period(
                            LocalDate.parse(previous.path("from").asText()),
                            LocalDate.parse(previous.path("to").asText()),
                            metric);
                if (screen != null
                        && screen.page().equals("stats")
                        && screen.from() != null
                        && !screen.to().isAfter(today))
                    yield new Period(screen.from(), screen.to(), metric);
                if (range.equals("그기간")) yield null;
                yield new Period(today.minusYears(1), today.minusDays(1), metric);
            }
        };
    }

    static JsonNode source(AiMapper.Turn turn) {
        var found =
                turn.response()
                        .path("sources")
                        .valueStream()
                        .filter(s -> s.path("tool").asText().equals("getPeriodStatistics"))
                        .map(s -> s.path("data"))
                        .filter(d -> d.hasNonNull("from") && d.hasNonNull("to"))
                        .toList();
        return found.size() == 1 ? found.getFirst() : null;
    }

    // Never copy free-form dates from the model. Only refer to verified result dates.
    static LocalDate referenceDate(AiMapper.Turn turn) {
        var data = source(turn);
        if (data == null) {
            String at = turn.response().at("/metadata/virtualAt").asText();
            if (turn.response().at("/metadata/reason").asText().equals("REVENUE")
                    && AiDialogue.revenue(turn.question()) == AiDialogue.Intent.REVENUE_TODAY
                    && !at.isBlank()) return LocalDateTime.parse(at).toLocalDate();
            return null;
        }
        if (!data.has("revenue")) return null;
        if (data.hasNonNull("selectedDate"))
            return LocalDate.parse(data.path("selectedDate").asText());
        if (data.path("from").equals(data.path("to")))
            return LocalDate.parse(data.path("from").asText());
        Set<String> days = new HashSet<>();
        for (var key : List.of("highest", "lowest")) {
            String date = data.path(key).path("date").asText();
            if (!date.isBlank()
                    && turn.response().at("/metadata/reason").asText().equals("OK")
                    && turn.response().path("answer").asText().contains(date)) days.add(date);
        }
        return days.size() == 1 ? LocalDate.parse(days.iterator().next()) : null;
    }

    private static String previousDay(Period query, AiReadService.PeriodTotals totals) {
        var comparison = totals.dailyComparison();
        boolean cash = query.measure() == Measure.PREVIOUS_RECEIPTS;
        String label = cash ? " 순수납액은 " : " 객실 매출은 ";
        if (comparison == null)
            return label + won(cash ? totals.periodNetReceiptsKrw() : totals.revenue())
                    + "입니다. 전날 기록이 없어 비교할 수 없습니다.";
        var change = cash ? comparison.receiptChange() : comparison.netChange();
        var earlier = comparison.earlier();
        var later = comparison.later();
        String current = label + won(cash ? later.periodNetReceiptsKrw() : later.revenue());
        if (change.deltaKrw() == 0) return current + "으로 전날과 같습니다.";
        String rate = change.changePct() == null
                ? "" : "(" + change.changePct().abs().toPlainString() + "%)";
        return current + "으로 전날 " + query.from() + "의 "
                + won(cash ? earlier.periodNetReceiptsKrw() : earlier.revenue()) + "보다 "
                + won(Math.abs(change.deltaKrw())) + rate
                + (change.deltaKrw() > 0 ? " 증가했습니다." : " 감소했습니다.");
    }

    static String answer(Period query, AiReadService.Period report) {
        var totals = report.totals();
        var first = report.coverage().from();
        if (totals == null) return "이 가상 호텔의 운영 통계는 " + first + "부터 제공되어 요청하신 기간은 확인할 수 없습니다.";
        boolean partial = query.from().isBefore(first);
        LocalDate from = partial ? first : query.from();
        String span = from.equals(query.to()) ? from.toString() : from + " ~ " + query.to();
        String result =
                switch (query.measure()) {
                    case HIGHEST, LOWEST -> {
                        boolean high = query.measure() == Measure.HIGHEST;
                        var value = high ? totals.highest() : totals.lowest();
                        if (value == null) yield " 중 마감된 날짜가 없어 순위를 확인할 수 없습니다.";
                        yield " 중 마감된 날짜 기준으로 "
                                + value.date()
                                + "에 객실 매출이 "
                                + won(value.revenue())
                                + "으로 가장 "
                                + (high ? "높았습니다." : "낮았습니다.");
                    }
                    case CANCELLATIONS -> "에 접수된 예약 중 " + totals.cancelled() + "건이 취소됐습니다.";
                    case BOOKINGS -> " 예약 접수는 " + totals.reservations() + "건입니다.";
                    case NO_SHOWS -> " 노쇼 확정은 " + totals.noShows() + "건입니다.";
                    case OCCUPANCY ->
                            String.format(
                                    Locale.ROOT,
                                    " 평균 점유율은 %.1f%%입니다.",
                                    totals.averageOccupancy() * 100);
                    case MONTHLY -> {
                        var months = new StringJoiner("\n");
                        for (var month : totals.monthly())
                            months.add("- " + month.month() + " · " + won(month.revenue()));
                        yield " 객실 매출은 "
                                + won(totals.revenue())
                                + "입니다."
                                + (months.length() == 0 ? "" : "\n\n" + months);
                    }
                    case PREVIOUS_DAY, PREVIOUS_RECEIPTS -> previousDay(query, totals);
                    case SALES -> " 객실 매출은 " + won(totals.revenue()) + "입니다.";
                    case RECEIPTS ->
                            " 순수납액은 " + won(totals.periodNetReceiptsKrw())
                                    + "입니다. 총결제액은 " + won(totals.periodGrossRevenueKrw())
                                    + ", 환불액은 " + won(totals.periodRefundKrw()) + "입니다.";
                };
        if (query.measure() == Measure.PREVIOUS_DAY || query.measure() == Measure.PREVIOUS_RECEIPTS) return query.to() + result;
        return (partial ? "기록이 있는 기간만 집계했습니다. " : "") + span + result;
    }
}
