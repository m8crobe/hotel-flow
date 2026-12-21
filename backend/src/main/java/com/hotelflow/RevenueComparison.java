package com.hotelflow;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** Only fully recorded, disjoint periods from the same request are comparable. */
record RevenueComparison(
        Window earlier,
        Window later,
        Change netChange,
        Change receiptChange,
        Change grossChange,
        Change refundChange,
        long combinedNetKrw,
        long averageDailyNetKrw,
        BigDecimal earlierSharePct,
        BigDecimal laterSharePct) {

    record Window(
            LocalDate from, LocalDate to, long revenue, long periodGrossRevenueKrw,
            long periodRefundKrw, long reservations, double averageOccupancy,
            long soldNights, Long adrKrw) {
        @com.fasterxml.jackson.annotation.JsonProperty
        long periodNetReceiptsKrw() {
            return periodGrossRevenueKrw - periodRefundKrw;
        }

        static Window day(Dashboard.PeriodStats day) {
            return new Window(day.date(), day.date(), day.revenue(), day.payments(),
                    day.refunds(), day.reservations(), day.occupancyRate(), day.soldNights(), day.adrKrw());
        }

        static Window complete(AiReadService.Period period) {
            var totals = period.totals();
            if (totals == null || period.from().isBefore(period.coverage().from())) return null;
            return new Window(period.from(), period.to(), totals.revenue(),
                    totals.periodGrossRevenueKrw(), totals.periodRefundKrw(),
                    totals.reservations(), totals.averageOccupancy(), totals.soldNights(), totals.adrKrw());
        }

        long days() {
            return ChronoUnit.DAYS.between(from, to) + 1;
        }
    }

    record Change(long deltaKrw, BigDecimal changePct) {
        static Change between(long before, long after) {
            long delta = Math.subtractExact(after, before);
            return new Change(delta, percent(delta, before));
        }
    }

    static RevenueComparison compare(Window a, Window b) {
        if (a == null || b == null) return null;
        Window earlier = a.from().isBefore(b.from()) ? a : b;
        Window later = earlier == a ? b : a;
        if (!earlier.to().isBefore(later.from())) return null;
        long total = Math.addExact(earlier.revenue(), later.revenue());
        return new RevenueComparison(
                earlier, later,
                Change.between(earlier.revenue(), later.revenue()),
                Change.between(earlier.periodNetReceiptsKrw(), later.periodNetReceiptsKrw()),
                Change.between(earlier.periodGrossRevenueKrw(), later.periodGrossRevenueKrw()),
                Change.between(earlier.periodRefundKrw(), later.periodRefundKrw()),
                total, average(total, earlier.days() + later.days()),
                share(earlier.revenue(), total), share(later.revenue(), total));
    }

    static long average(long total, long days) {
        return BigDecimal.valueOf(total)
                .divide(BigDecimal.valueOf(days), 0, RoundingMode.HALF_UP).longValueExact();
    }

    static BigDecimal share(long part, long total) {
        return part < 0 || part > total ? null : percent(part, total);
    }

    private static BigDecimal percent(long value, long base) {
        if (base <= 0) return null;
        return BigDecimal.valueOf(value).movePointRight(2)
                .divide(BigDecimal.valueOf(base), 1, RoundingMode.HALF_UP);
    }
}
