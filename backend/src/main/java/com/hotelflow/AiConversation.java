package com.hotelflow;

import static com.hotelflow.Problem.require;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

/** References are scoped to the current conversation. Prices and statuses are read anew. */
record AiConversation(Screen screen, String booking, Period sales, Fact fact) {
    enum Fact {
        STAY_DATES,
        PAID_AMOUNT,
        PERIOD_SALES
    }

    record Period(
            LocalDate from,
            LocalDate to,
            @com.fasterxml.jackson.annotation.JsonIgnore AiStatistics.Measure measure) {
        Period(LocalDate from, LocalDate to) {
            this(from, to, AiStatistics.Measure.SALES);
        }
    }

    record Screen(String page, Integer room, String reservationNo, LocalDate from, LocalDate to) {
        Screen {
            require(
                    page != null
                            && Set.of(
                                            "overview",
                                            "rooms",
                                            "calendar",
                                            "trace",
                                            "reservations",
                                            "payments",
                                            "events",
                                            "stats",
                                            "chat",
                                            "usage",
                                            "ax")
                                    .contains(page),
                    "INVALID_INPUT");
            require(room == null || (room >= 100 && room <= 9999), "INVALID_INPUT");
            require(
                    reservationNo == null || reservationNo.matches("R[0-9]{6,12}"),
                    "INVALID_INPUT");
            require(
                    (from == null && to == null)
                            || (from != null
                                    && to != null
                                    && !to.isBefore(from)
                                    && from.getYear() >= 1
                                    && to.getYear() <= 9999
                                    && ChronoUnit.DAYS.between(from, to) < 366),
                    "INVALID_INPUT");
        }

        Map<String, Object> view() {
            var data = new LinkedHashMap<String, Object>();
            data.put("page", page);
            if (room != null) data.put("room", room);
            if (from != null) data.put("range", new Period(from, to));
            return data;
        }
    }

    private static final Pattern DAILY_SALES =
            Pattern.compile(
                    "(?:(?:저희|우리)?호텔)?(?:(\\d{4})[년-]|(\\d{1,3})년전)?(\\d{1,2})[월-](\\d{1,2})일?(?:의)?(?:(?:객실|순)?매출|순?수납|총?결제|환불)(?:액|금액)?(?:이|은|을)?(?:얼마야|알려줘|보여줘)?");
    private static final Pattern MONEY_FOLLOW =
            Pattern.compile(
                    "(?=.*(?:결제|환불|수납|매출|금액|얼마|그날|그기간|다시알려줘))(?:그럼|그날|그날의|그기간)?(?:총?결제(?:액|금액)?|환불액?|순?수납액?|(?:순|객실)?매출액?|금액)?(?:은|이|을)?(?:얼마야|얼마냐고|왜안나와|다시알려줘|알려줘)?");
    private static final Pattern STAY_DATE =
            Pattern.compile(
                    "(?:다시봐|그럼)?(?:내가|내|그|해당|나의)?(?:[0-9]{1,2}월)?(?:예약(?:한게|은|이|한|일|날짜)?)?(?:며칠|몇일|언제|입실일|퇴실일|체크인날짜|날짜)(?:에예약했|에|인지|이지|이야|껀데|야|지|더라|어|은|알려줘|날짜|[?])*");
    private static final Pattern PAID =
            Pattern.compile("(?:그럼|그예약|내가)?(?:얼마(?:냈어|결제했어|지불했어)|결제금액(?:이얼마야|은|알려줘)?)");

    static AiConversation resolve(
            String question,
            Screen screen,
            List<AiMapper.Turn> history,
            LocalDate today,
            AiSafety safety) {
        String q = AiDialogue.compact(question);
        var period = period(q, history, today, screen);
        if (period != null && period.measure() == AiStatistics.Measure.RECEIPTS && q.contains("매출"))
            period = new Period(period.from(), period.to());
        if (period != null && period.measure() == AiStatistics.Measure.SALES
                && (q.contains("결제") || q.contains("환불") || q.contains("수납"))) {
            period = new Period(period.from(), period.to(), AiStatistics.Measure.RECEIPTS);
        }
        String no = safety.reservation(question);
        if (no == null && screen != null) no = screen.reservationNo();
        if (no == null && !history.isEmpty() && !AiDialogue.latestBooking(q)) {
            var last = history.getLast();
            no = last.response().at("/metadata/bookingRef").asText(null);
            if (no == null
                    && last.response()
                            .path("sources")
                            .valueStream()
                            .anyMatch(
                                    src ->
                                            src.path("tool")
                                                            .asText()
                                                            .equals("getReservationProcessTrace")
                                                    && !src.path("data").isEmpty()))
                no = safety.reservation(last.question());
        }
        Fact fact = null;
        if (period != null) fact = Fact.PERIOD_SALES;
        else if (no != null) {
            String rest = AiDialogue.compact(safety.withoutReservation(q));
            if (STAY_DATE.matcher(rest).matches()) fact = Fact.STAY_DATES;
            if (PAID.matcher(rest).matches()) fact = Fact.PAID_AMOUNT;
        }
        return new AiConversation(screen, no, period, fact);
    }

    private static Period period(
            String q, List<AiMapper.Turn> history, LocalDate today, Screen screen) {
        var quick = AiStatistics.resolve(q, today, history, screen);
        if (quick != null) return quick;
        if (q.matches("(오늘|어제|이번달|지난달)(?:의)?(?:순?수납|총?결제|환불)액?(?:이|은|을)?(?:얼마야|알려줘|보여줘)?")) {
            var month = today.withDayOfMonth(1);
            if (q.startsWith("어제")) return new Period(today.minusDays(1), today.minusDays(1));
            if (q.startsWith("지난달")) return new Period(month.minusMonths(1), month.minusDays(1));
            return new Period(q.startsWith("이번달") ? month : today, today);
        }
        var day = DAILY_SALES.matcher(q);
        if (day.matches()) {
            try {
                int year = today.getYear();
                if (day.group(1) != null) year = Integer.parseInt(day.group(1));
                if (day.group(2) != null) year -= Integer.parseInt(day.group(2));
                var date =
                        LocalDate.of(
                                year,
                                Integer.parseInt(day.group(3)),
                                Integer.parseInt(day.group(4)));
                if (day.group(1) == null && day.group(2) == null && date.isAfter(today))
                    date = LocalDate.of(year - 1, date.getMonth(), date.getDayOfMonth());
                if (!date.isAfter(today) && date.getYear() > 0) return new Period(date, date);
            } catch (DateTimeException ignored) {
                // Leave ambiguous dates to a clarification.
            }
            return null;
        }
        if (q.isEmpty() || !MONEY_FOLLOW.matcher(q).matches()) return null;
        if (!history.isEmpty() && !q.matches("(?:총결제액|환불액|순매출|매출액?)(?:알려줘|보여줘)?")) {
            var previous = previousPeriod(history.getLast());
            if (previous != null) return previous;
        }
        if (screen != null
                && screen.page().equals("stats")
                && screen.from() != null
                && !screen.to().isAfter(today)
                && ChronoUnit.DAYS.between(screen.from(), screen.to()) < 366)
            return new Period(screen.from(), screen.to());
        return history.isEmpty() ? null : previousPeriod(history.getLast());
    }

    private static Period previousPeriod(AiMapper.Turn previous) {
        var data = AiStatistics.source(previous);
        if (data == null) return null;
        var day = AiStatistics.referenceDate(previous);
        var metric = data.path("metric").asText().contains("수납")
                ? AiStatistics.Measure.RECEIPTS : AiStatistics.Measure.SALES;
        if (day != null) return new Period(day, day, metric);
        return new Period(
                LocalDate.parse(data.path("from").asText()),
                LocalDate.parse(data.path("to").asText()), metric);
    }
}
