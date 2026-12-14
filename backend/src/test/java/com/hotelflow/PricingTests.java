package com.hotelflow;

import static com.hotelflow.Hotel.*;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

class PricingTests {
    private final Product product =
            new Product("DLX-D", "DLX", "D", "디럭스 더블", 2, 3, 150000, 30000, 30, 5);
    private final Rule rule = new Rule(1, 20, 130, 90, 30000, 15000, 10000, 30000);

    @Test
    void weekendOnlyAppliesToFridayAndSaturdayAndBedIsNotMultiplied() {
        LocalDate start = LocalDate.of(2026, 1, 29);
        Quote q = Pricing.quote(product, rule, start, start.plusDays(4), 3);
        assertThat(q.nights())
                .extracting(Night::total)
                .containsExactly(165000L, 192000L, 192000L, 165000L);
        assertThat(q.cleaningMinutes()).isEqualTo(35);
    }

    @Test
    void seasonSwitchOccursPerNight() {
        LocalDate start = LocalDate.of(2026, 6, 30);
        Quote q = Pricing.quote(product, rule, start, start.plusDays(2), 2);
        assertThat(q.nights()).extracting(Night::total).containsExactly(150000L, 195000L);
        assertThat(q.extraBedApplied()).isFalse();
    }

    @Test
    void invalidPeriodAndZeroGuestsAreRejected() {
        LocalDate start = LocalDate.of(2026, 6, 30);
        assertThatThrownBy(() -> Pricing.quote(product, rule, start, start, 1))
                .hasMessage("INVALID_PERIOD");
        assertThatThrownBy(() -> Pricing.quote(product, rule, start, start.plusDays(1), 0))
                .hasMessage("CAPACITY_EXCEEDED");
    }
}
