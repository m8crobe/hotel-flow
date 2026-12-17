package com.hotelflow;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.google.genai.metadata.GoogleGenAiUsage;

import java.util.Set;

/** Only bounded provider codes and counters may reach the log, never a payload or an exception. */
record AiCallMetrics(String finish, int prompt, int candidates, Integer thoughts, int total) {
    private static final Logger LOG = LoggerFactory.getLogger(AiCallMetrics.class);
    private static final Set<String> FINISH =
            Set.of(
                    "STOP",
                    "MAX_TOKENS",
                    "SAFETY",
                    "RECITATION",
                    "BLOCKLIST",
                    "PROHIBITED_CONTENT",
                    "SPII",
                    "MALFORMED_FUNCTION_CALL",
                    "UNEXPECTED_TOOL_CALL",
                    "OTHER");

    static AiCallMetrics from(ChatResponse response) {
        if (response == null) return new AiCallMetrics("UNKNOWN", 0, 0, null, 0);
        var tokens = response.getMetadata().getUsage();
        var result = response.getResult();
        String reason = result == null ? null : result.getMetadata().getFinishReason();
        return new AiCallMetrics(
                reason != null && FINISH.contains(reason) ? reason : "UNKNOWN",
                tokens.getPromptTokens(),
                tokens.getCompletionTokens(),
                tokens instanceof GoogleGenAiUsage g ? g.getThoughtsTokenCount() : null,
                tokens.getTotalTokens());
    }

    int output() {
        // Reported total may already include reasoning. Never add it a second time.
        return Math.max(candidates + (thoughts == null ? 0 : thoughts), total - prompt);
    }

    void warn(int round, String code) {
        LOG.warn(
                "AI reason={} finishReason={} prompt={} candidates={} thoughts={} round={}"
                    + " retries=0",
                code,
                finish,
                prompt,
                candidates,
                thoughts,
                round);
    }
}
