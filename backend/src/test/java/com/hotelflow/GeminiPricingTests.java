package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.Route.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

class GeminiPricingTests {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 21);
    private static final String ID = "gemini-helium";

    private static String table(String input, String output) {
        return """
                # Gemini Developer API pricing
                ## Gemini Helium {#gemini-helium}

                *[`gemini-helium`](/docs/models/gemini-helium)*

                Standard

                <table>
                <thead><tr><th>Feature</th><th>Free Tier</th><th>Paid Tier, per 1M tokens in USD</th></tr></thead>
                <tbody>
                <tr><th>Input price</th><th>Free of charge</th><th>%s</th></tr>
                <tr><td>Output price (including thinking tokens)</td><td>Free of charge</td><td>%s</td></tr>
                </tbody></table>
                """.formatted(input, output);
    }

    @Test
    void standardOnlyAndExactModelId() {
        String base = table("$1.50", "$7.50");
        String batch = table("$0.75", "$3.75");
        var prices = GeminiPricing.parse(base + "\nBatch\n" + batch.substring(batch.indexOf("<table>")), TODAY);
        assertThat(prices).containsOnlyKeys(ID);
        assertThat(prices.get(ID).input()).isEqualByComparingTo("1.5");
        assertThat(prices.get(ID).output()).isEqualByComparingTo("7.5");
        for (String invalid : List.of(base + batch, base.replace("Standard", "Flex"),
                base.replace("1M", "1K"), base.replace("USD", "EUR"),
                base.replace("{#gemini-helium}", "{#gemini-4-helium}"),
                base.replace("Output price", "Image price"), base.replace("</table>", "")))
            assertThat(GeminiPricing.parse(invalid, TODAY)).isEmpty();
    }

    @Test
    void neverGuessUnknownPricesOrUseAudio() {
        for (String invalid : List.of("$0", "$-1", "$0.00", "$1 or $2", "free", "$9 per image",
                "$1 (audio)", "$0.10 / 100 tokens", "$1e6", "$3.00 (text) $7.00 (video)"))
            assertThat(GeminiPricing.parse(table("$1", invalid), TODAY)).isEmpty();
        var prices = GeminiPricing.parse(table("$0.50 (text / image / video) $1.00 (audio)", "$3"), TODAY);
        assertThat(prices.get(ID).input()).isEqualByComparingTo("0.50");
    }

    @Test
    void promptTierAndDatedIncrease() {
        var tier = table("$2.00, prompts <= 200k tokens    $4.00, prompts > 200k tokens",
                "$12.00, prompts <= 200k tokens    $18.00, prompts > 200k");
        var price = GeminiPricing.parse(tier, TODAY).get(ID);
        assertThat(price.input()).isEqualByComparingTo("2");
        assertThat(price.output()).isEqualByComparingTo("12");
        var promo = table("$0.75 through December 31, 2026.   $1.50 starting January 1, 2027.", "$7");
        assertThat(GeminiPricing.parse(promo, TODAY).get(ID).input()).isEqualByComparingTo("0.75");
        assertThat(GeminiPricing.parse(promo, TODAY.plusDays(11)).get(ID).input()).isEqualByComparingTo("1.5");
        assertThat(GeminiPricing.parse(promo.replace("January 1", "January 3"), TODAY)).isEmpty();
    }

    private AiSettings settings() {
        return new AiSettings(AiRoutingPolicy.ServerMode.PAID_FIRST, "8",
                BigDecimal.valueOf(3), BigDecimal.valueOf(15),
                AiRoutingPolicy.Mode.AUTO_PAID_FIRST, BigDecimal.ONE, 10, 10, 10, 1024,
                ID, "gemini-4-free", List.of(
                        new AiSettings.Model("gemini-4-old", PAID, "보통", "2", "10", null),
                        new AiSettings.Model("gemini-4-free", FREE, "무료", "0", "0", null)));
    }

    @Test
    void bothStandardPricesMustStayWithinInclusiveLimits() throws Exception {
        var settings = settings();
        var gateway = mock(GeminiGateway.class);
        when(gateway.enabled(PAID)).thenReturn(true);
        String neon = "gemini-4-neon";
        String carbon = "gemini-4-carbon";
        String highInput = "gemini-high-input";
        String highOutput = "gemini-high-output";
        var boundary = new GeminiPricing.Rates(new BigDecimal("3.00"), new BigDecimal("15.00"));
        var above = new GeminiPricing.Rates(new BigDecimal("4"), new BigDecimal("20"));
        when(gateway.chatModels(PAID)).thenReturn(Set.of(neon, carbon, highInput, highOutput))
                .thenReturn(Set.of(neon));
        var pricing = mock(GeminiPricing.class);
        when(pricing.fetch()).thenReturn(Map.of(neon, boundary, carbon, above,
                        highInput, new GeminiPricing.Rates(new BigDecimal("3.000001"), boundary.output()),
                        highOutput, new GeminiPricing.Rates(boundary.input(), new BigDecimal("15.000001"))))
                .thenReturn(Map.of(neon, above))
                .thenThrow(new IOException())
                .thenReturn(Map.of(neon, boundary));
        var catalog = new GeminiCatalog(gateway, settings, pricing, true);
        var policy = new AiRoutingPolicy(settings, gateway, catalog);
        var pref = new AiRoutingPolicy.Preference(AiRoutingPolicy.Mode.AUTO_PAID_FIRST, neon);
        try {
            assertThat(catalog.refresh()).isTrue();
            assertThat(policy.activeModels()).extracting(AiSettings.Model::model).containsExactly(neon);
            assertThat(policy.snapshot().overLimit()).containsExactlyInAnyOrder(highInput, highOutput, carbon);
            assertThat(policy.snapshot().pending()).isEmpty();
            assertThat(policy.price(pref, PAID).cost(1, 1)).isEqualTo(18);
            assertThat(catalog.refresh()).isTrue();
            assertThat(policy.selectable(neon, PAID)).isFalse();
            assertThat(policy.price(pref, PAID)).isNull();
            assertThat(catalog.refresh()).isFalse();
            assertThat(policy.snapshot().overLimit()).containsExactly(neon);
            assertThat(policy.snapshot().pending()).isEmpty();
            assertThat(policy.activeModels()).isEmpty();
            assertThat(catalog.refresh()).isTrue();
            assertThat(policy.selectable(neon, PAID)).isTrue();
            assertThat(policy.snapshot().overLimit()).isEmpty();
        } finally {
            catalog.close();
        }
    }

    @Test
    void refreshRequiresBothSourcesAndExpiresStaleRates() throws Exception {
        var settings = settings();
        var gateway = mock(GeminiGateway.class);
        when(gateway.enabled(any())).thenReturn(true);
        when(gateway.chatModels(PAID)).thenReturn(Set.of(ID, "gemini-4-old", "gemini-4-helium", "gemini-4-free"));
        when(gateway.chatModels(FREE)).thenReturn(Set.of("gemini-4-free", ID));
        var pricing = mock(GeminiPricing.class);
        when(pricing.fetch()).thenReturn(GeminiPricing.parse(table("$1", "$7") + table("$3", "$12").replace(ID, "gemini-4-old"), TODAY))
                .thenReturn(GeminiPricing.parse(table("$2", "$9"), TODAY))
                .thenThrow(new IOException());
        var clock = mock(Clock.class);
        var now = Instant.parse("2026-12-21T00:00:00Z");
        when(clock.instant()).thenReturn(now);
        var catalog = new GeminiCatalog(gateway, settings, pricing, true, clock);
        var policy = new AiRoutingPolicy(settings, gateway, catalog);
        var pref = new AiRoutingPolicy.Preference(AiRoutingPolicy.Mode.AUTO_PAID_FIRST, ID);
        try {
            assertThat(policy.selectable("gemini-4-old", PAID)).isFalse();
            assertThat(catalog.refresh()).isTrue();
            assertThat(policy.selectable(ID, PAID)).isTrue();
            assertThat(policy.resolve(null).model()).isEqualTo(ID);
            assertThat(policy.selectable("gemini-4-old", PAID)).isTrue();
            assertThat(policy.selectable(ID, FREE)).isFalse();
            assertThat(policy.resolve(pref)).isEqualTo(pref);
            assertThat(policy.price(pref, PAID).cost(10, 1)).isEqualTo(17);
            assertThat(policy.snapshot().pending()).containsExactly("gemini-4-helium");
            assertThat(catalog.refresh()).isTrue();
            assertThat(policy.price(pref, PAID).cost(10, 1)).isEqualTo(29);
            assertThat(policy.selectable("gemini-4-old", PAID)).isFalse();
            assertThat(catalog.refresh()).isFalse();
            assertThat(policy.selectable(ID, PAID)).isTrue();
            when(clock.instant()).thenReturn(now.plus(Duration.ofHours(48)));
            assertThat(policy.price(pref, PAID)).isNull();
            assertThat(policy.price(pref, FREE).model()).isEqualTo("gemini-4-free");
            assertThat(policy.resolve(pref)).isEqualTo(pref);
        } finally {
            catalog.close();
        }
    }
}
