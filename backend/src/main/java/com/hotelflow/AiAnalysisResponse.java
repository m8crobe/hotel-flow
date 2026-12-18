package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.*;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.*;
import java.util.List;

public record AiAnalysisResponse(
        String hotelName,
        String answer,
        String summary,
        List<String> risks,
        List<String> recommendations,
        List<Source> sources,
        Metadata metadata) {
    public record Source(
            String id, String tool, String section, LocalDateTime virtualAt, JsonNode data) {}

    public record Metadata(
            String requestId,
            LocalDateTime virtualAt,
            Instant respondedAt,
            Mode mode,
            Route apiType,
            String model,
            long latencyMs,
            int inputTokens,
            int outputTokens,
            BigDecimal estimatedUsd,
            BigDecimal estimatedKrw,
            BigDecimal priorAttemptUsd,
            boolean usageUncertain,
            String reason,
            String selectedModel,
            String switchReason,
            String bookingRef,
            String providerModel) {}
}
