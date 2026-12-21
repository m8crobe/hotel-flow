package com.hotelflow;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

class RevenueComparisonTests {
    private RevenueComparison.Window window(int start, int end, long net) {
        return new RevenueComparison.Window(
                LocalDate.of(2026, 12, start), LocalDate.of(2026, 12, end),
                net, Math.max(net, 0), Math.max(-net, 0), 0, 0, 0, null);
    }

    @Test
    void weightDailyAverageByRecordedDaysAndRejectOverlap() {
        var first = window(1, 3, 100);
        var next = window(8, 8, 202);
        var result = RevenueComparison.compare(next, first);
        assertThat(result.averageDailyNetKrw()).isEqualTo(76);
        assertThat(result.netChange().changePct()).isEqualByComparingTo("102.0");
        assertThat(result.laterSharePct()).isEqualByComparingTo("66.9");
        assertThat(RevenueComparison.compare(first, window(3, 4, 300))).isNull();
        assertThat(RevenueComparison.compare(first, null)).isNull();
    }

    @Test
    void negativeOrZeroBaseKeepsDeltaWithoutMisleadingPercentages() {
        var loss = window(2, 2, -55);
        var change = RevenueComparison.compare(loss, window(3, 3, 154));
        assertThat(change.netChange().deltaKrw()).isEqualTo(209);
        assertThat(change.netChange().changePct()).isNull();
        assertThat(change.earlierSharePct()).isNull();
        assertThat(change.laterSharePct()).isNull();
        assertThat(RevenueComparison.compare(window(1, 1, 0), loss).netChange().changePct()).isNull();
        assertThat(RevenueComparison.average(-55, 2)).isEqualTo(-28);
    }
}
