package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.Route.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.genai.types.HttpOptions;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicReference;

class GeminiCatalogTests {
    @Test
    void syncFromSdkPagesPreservesPricesAndLastCompleteList() throws Exception {
        var env = new MockEnvironment();
        for (var source : new YamlPropertySourceLoader().load("app", new ClassPathResource("application.yml")))
            env.getPropertySources().addLast(source);
        var settings = Binder.get(env).bind("hotel-flow.ai", AiSettings.class).get();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var body = new AtomicReference<>("""
                {"models":[{"name":"models/gemini-4-hydrogen","supportedGenerationMethods":["generateContent"]}],
                 "nextPageToken":"second"}
                """);
        server.createContext("/", exchange -> {
            String page = exchange.getRequestURI().toString().contains("second") ? """
                    {"models":[{"name":"models/gemini-4-helium","supportedGenerationMethods":["generateContent"]},
                    {"name":"models/gemini-4-image","supportedGenerationMethods":["generateContent"]},
                    {"name":"models/gemini-4-other","supportedGenerationMethods":["embedContent"]}]}
                    """ : body.get();
            var bytes = page.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        var gateway = new GeminiGateway(settings, "test", "", HttpOptions.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort()));
        var pricing = org.mockito.Mockito.mock(GeminiPricing.class);
        var rates = new GeminiPricing.Rates(java.math.BigDecimal.ONE, java.math.BigDecimal.TEN);
        org.mockito.Mockito.when(pricing.fetch()).thenReturn(java.util.Map.of(
                "gemini-4-hydrogen", rates, "gemini-4-neon", rates));
        var catalog = new GeminiCatalog(gateway, settings, pricing, false);
        var policy = new AiRoutingPolicy(settings, gateway, catalog);
        try {
            catalog.refresh();
            assertThat(policy.snapshot().pending()).containsExactly("gemini-4-helium");
            assertThat(policy.selectable("gemini-4-helium", PAID)).isFalse();
            assertThat(policy.selectable("gemini-4-hydrogen", PAID)).isTrue();
            assertThat(policy.selectable("gemini-4-neon", PAID)).isFalse();
            assertThat(policy.selectable("gemini-3.5-flash-lite", FREE)).isFalse();
            assertThat(policy.resolve(null).model()).isEqualTo("gemini-4-hydrogen");
            var saved = new AiRoutingPolicy.Preference(AiRoutingPolicy.Mode.AUTO_PAID_FIRST,"gemini-4-neon");
            assertThat(policy.resolve(saved)).isEqualTo(saved);
            var state = new AiRoutingPolicy.State("2026-12",0,0,false,false,null,null,
                    java.time.Instant.parse("2026-12-21T00:00:00Z"));
            assertThat(policy.exclusion(state,saved,PAID)).isEqualTo("UNAVAILABLE");
            body.set("{}");
            catalog.refresh();
            assertThat(policy.snapshot().pending()).containsExactly("gemini-4-helium");
            body.set("""
                    {"models":[{"name":"models/gemini-4-neon","supportedGenerationMethods":["generateContent"]}]}
                    """);
            catalog.refresh();
            assertThat(policy.snapshot().pending()).isEmpty();
            assertThat(policy.selectable("gemini-4-hydrogen", PAID)).isFalse();
            assertThat(policy.selectable("gemini-4-neon", PAID)).isTrue();
        } finally {
            catalog.close();
            gateway.close();
            server.stop(0);
        }
    }
}
