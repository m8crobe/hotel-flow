package com.hotelflow;

import static com.hotelflow.Problem.require;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

interface PolicySearchService {
    record Excerpt(String section, String title, String text) {}

    List<Excerpt> search(String query, int version, int k);
}

@Service
class MarkdownPolicySearchService implements PolicySearchService {
    private final List<Excerpt> sections = new ArrayList<>();

    MarkdownPolicySearchService() throws IOException {
        this(new ClassPathResource("hotel-policy-v1.md"));
    }

    MarkdownPolicySearchService(ClassPathResource document) throws IOException {
        String markdown = document.getContentAsString(StandardCharsets.UTF_8);
        for (String block : markdown.split("(?m)^## ")) {
            if (block.startsWith("#")) continue;
            String[] lines = block.strip().split("\\R", 2);
            sections.add(
                    new Excerpt(
                            "hotel-policy-v1#" + (sections.size() + 1),
                            lines[0],
                            lines[1].strip()));
        }
    }

    public List<Excerpt> search(String query, int version, int k) {
        require(
                query != null
                        && !query.isBlank()
                        && query.matches("[가-힣a-zA-Z0-9 ]{1,60}")
                        && !AiSafety.unsafe(query)
                        && k >= 1
                        && k <= 3
                        && version == 1,
                "AI_TOOL_ARGUMENT");
        var words = Arrays.stream(query.strip().split(" +")).distinct().toList();
        record Match(Excerpt excerpt, int score) {}
        return sections.stream()
                .map(
                        e ->
                                new Match(
                                        e,
                                        words.stream()
                                                .mapToInt(
                                                        w ->
                                                                (e.title().contains(w) ? 3 : 0)
                                                                        + (e.text().contains(w)
                                                                                ? 1
                                                                                : 0))
                                                .sum()))
                .filter(m -> m.score() > 0)
                .sorted(
                        Comparator.comparingInt(Match::score)
                                .reversed()
                                .thenComparing(m -> m.excerpt().section()))
                .limit(k)
                .map(Match::excerpt)
                .toList();
    }
}
