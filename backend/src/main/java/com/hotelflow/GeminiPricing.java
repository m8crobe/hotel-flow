package com.hotelflow;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.Pattern;

/** Only the public, English Developer API Standard text rates. No credentials or chat data. */
@Component
class GeminiPricing {
    static final String SOURCE = "https://aistudio.google.com/docs/pricing.md";
    private static final int MAX_BYTES = 2_000_000;
    private static final Pattern HEADING =
            Pattern.compile("^Gemini [^\\n]+ \\{#(gemini-[a-z0-9.-]+)}\\n");
    private static final Pattern STANDARD = Pattern.compile("(?m)^Standard\\s*<table>");
    private static final String USD = "\\$([0-9]{1,6}(?:\\.[0-9]{1,6})?)";
    private static final Pattern TEXT = Pattern.compile(
            USD + "(?: \\(text(?: / (?:image|video|audio))*\\)(?: " + USD + " \\(audio\\))?)?");
    private static final Pattern SHORT = Pattern.compile(
            USD + ", prompts <= 200k(?: tokens)? " + USD + ", prompts > 200k(?: tokens)?");
    private static final Pattern DATED = Pattern.compile(
            USD + " through ([A-Za-z]+ [0-9]{1,2}, [0-9]{4})\\. "
                    + USD + " starting ([A-Za-z]+ [0-9]{1,2}, [0-9]{4})\\.");
    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("MMMM d, uuuu", Locale.US).withResolverStyle(ResolverStyle.STRICT);

    record Rates(BigDecimal input, BigDecimal output) {
        String level() {
            if (output.compareTo(new BigDecimal("7.50")) <= 0) return "저렴";
            return output.compareTo(new BigDecimal("12")) <= 0 ? "보통" : "고가";
        }
    }

    Map<String, Rates> fetch() throws IOException {
        var response = Jsoup.connect(SOURCE).header("Accept", "text/markdown")
                .followRedirects(false).timeout(15000).maxBodySize(MAX_BYTES)
                .ignoreContentType(true).execute();
        if (response.statusCode() != 200 || response.bodyAsBytes().length >= MAX_BYTES
                || !"text/markdown".equalsIgnoreCase(
                        Objects.toString(response.contentType(), "").split(";")[0]))
            throw new IOException("Unexpected pricing response");
        return parse(response.body(), LocalDate.now(ZoneOffset.UTC));
    }

    static Map<String, Rates> parse(String markdown, LocalDate today) {
        var prices = new TreeMap<String, Rates>();
        var seen = new HashSet<String>();
        String page = markdown.replace("\r\n", "\n");
        if (!page.contains("# Gemini Developer API pricing\n")) return Map.of();
        for (var section : page.split("(?m)^## ")) {
            var heading = HEADING.matcher(section);
            if (!heading.find()) continue;
            String id = heading.group(1);
            if (!GeminiGateway.chatModelId(id)) continue;
            if (!seen.add(id)) {
                prices.remove(id);
                continue;
            }
            var standard = STANDARD.matcher(section);
            if (!standard.find()) continue;
            int start = standard.end() - "<table>".length();
            int end = section.indexOf("</table>", start);
            if (end < 0 || standard.find()
                    || !section.substring(0, start).contains("[`" + id + "`](/docs/models/" + id + ")"))
                continue;
            var table = Jsoup.parse(section.substring(start, end + 8)).selectFirst("table");
            if (table == null || !table.select("thead tr > th").eachText().equals(
                    List.of("Feature", "Free Tier", "Paid Tier, per 1M tokens in USD"))) continue;
            var rates = rows(table, today);
            if (rates != null) prices.put(id, rates);
        }
        return Map.copyOf(prices);
    }

    private static Rates rows(Element table, LocalDate today) {
        BigDecimal input = null, output = null;
        for (var row : table.select("tbody > tr")) {
            var cells = row.children();
            if (cells.isEmpty()) continue;
            String label = cells.first().text();
            if (!label.startsWith("Input price") && !label.startsWith("Output price")) continue;
            if (cells.size() != 3 || !row.select("[colspan], [rowspan]").isEmpty()) return null;
            var value = textRate(cells.last().text(), today);
            if (value == null || value.signum() <= 0) return null;
            switch (label) {
                case "Input price", "Input price (text, image, video)" -> {
                    if (input != null) return null;
                    input = value;
                }
                case "Output price", "Output price (including thinking tokens)" -> {
                    if (output != null) return null;
                    output = value;
                }
                default -> { return null; }
            }
        }
        return input == null || output == null ? null : new Rates(input, output);
    }

    private static BigDecimal textRate(String cell, LocalDate today) {
        var text = TEXT.matcher(cell);
        if (text.matches()) return new BigDecimal(text.group(1));
        var tier = SHORT.matcher(cell);
        if (tier.matches() && AiModelRunner.MAX_INPUT_BYTES <= 200_000)
            return new BigDecimal(tier.group(1));
        var dated = DATED.matcher(cell);
        if (!dated.matches()) return null;
        try {
            var change = LocalDate.parse(dated.group(4), DATE);
            if (!LocalDate.parse(dated.group(2), DATE).plusDays(1).equals(change)) return null;
            var current = new BigDecimal(dated.group(1));
            var next = new BigDecimal(dated.group(3));
            if (!today.isBefore(change)) return next;
            // A snapshot may be used across midnight until the next successful refresh.
            return today.plusDays(2).isBefore(change) ? current : current.max(next);
        } catch (DateTimeException invalid) {
            return null;
        }
    }
}
