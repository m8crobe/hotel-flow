package com.hotelflow;

import static com.hotelflow.GuestDemand.*;
import static com.hotelflow.Hotel.*;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

class GuestDemandTests {
    @Test
    void seedReproducesHourlyPoissonSamplesWithExpectedMeanAndVariance() {
        var friday = LocalDateTime.of(2026, 7, 3, 16, 0);
        double rate = rate(friday);
        assertThat(rate).isCloseTo(2 * 1.5 * 1.3 * 1.4, within(1e-10));
        assertThat(rate(friday.withHour(2))).isLessThan(rate);
        assertThat(rate(friday.minusDays(1))).isLessThan(rate);
        assertThat(rate(friday.minusWeeks(24))).isLessThan(rate);
        var left = random(218, "hour/" + friday);
        var right = random(218, "hour/" + friday);
        double sum = 0, squares = 0;
        int count = 20_000;
        for (int i = 0; i < count; i++) {
            int n = poisson(left, rate);
            assertThat(n).isEqualTo(poisson(right, rate));
            sum += n;
            squares += n * n;
        }
        double mean = sum / count;
        assertThat(mean).isCloseTo(rate, within(0.1));
        assertThat(squares / count - mean * mean).isCloseTo(rate, within(0.25));
    }

    @Test
    void scarceAndExpensiveRoomsConvertLessAndWalkInsNeedReadyRooms() {
        int baseline = purchases(150000, 4, 4, false);
        assertThat(baseline).isGreaterThan(purchases(300000, 4, 4, false));
        assertThat(baseline).isGreaterThan(purchases(150000, 1, 1, false));
        assertThat(purchases(150000, 0, 0, false)).isZero();
        assertThat(purchases(150000, 4, 0, true)).isZero();
        assertThat(purchases(150000, 4, 4, true)).isPositive();
    }

    private int purchases(int price, int available, int ready, boolean walk) {
        var p = new Product("DLX-D", "DLX", "D", "디럭스 더블", 2, 3, price, 30000, 30, 5);
        var d = LocalDate.of(2026, 6, 18);
        var rule = new Rule(1, 20, 130, 90, 30000, 15000, 10000, 30000);
        var q = Pricing.quote(p, rule, d, d.plusDays(1), 2);
        var offers = List.of(new Offer(p, q, 4, ready, available, 4 - available, 0, 4));
        var rng = random(215L, "selection");
        int sales = 0;
        for (int i = 0; i < 2000; i++) {
            if (choose(rng, walk ? Profile.IMPULSE : Profile.COUPLE, offers, walk) != null) sales++;
        }
        return sales;
    }
}
