package com.hotelflow;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem.HttpMethod;
import io.swagger.v3.oas.models.media.*;
import io.swagger.v3.oas.models.responses.*;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
class ApiDocumentation {
    @Bean
    OpenApiCustomizer errorResponses() {
        return api -> {
            var schema = new ObjectSchema();
            schema.addProperty("code", new StringSchema().description("업무 오류 코드"));
            schema.addProperty("message", new StringSchema().description("한국어 안내"));
            schema.required(List.of("code", "message"));
            api.getComponents().addSchemas("ApiError", schema);
            api.getPaths()
                    .forEach(
                            (path, item) ->
                                    item.readOperationsMap()
                                            .forEach((method, op) -> describe(path, method, op)));
        };
    }

    private static void describe(String path, HttpMethod method, Operation op) {
        if (path.equals("/api/health")) return;
        var responses = op.getResponses();
        if (method != HttpMethod.GET || op.getParameters() != null) {
            add(responses, "400", "입력 형식 또는 업무 조건 오류", "INVALID_INPUT");
        }
        if (op.getSecurity() == null || op.getSecurity().isEmpty()) return;
        add(responses, "401", "샌드박스 토큰 무효 또는 만료", "SANDBOX_INVALID_OR_EXPIRED");
        add(responses, "503", "샌드박스 일시 조회 불가", "SANDBOX_UNAVAILABLE");
        add(responses, "403", "샌드박스 토큰 누락", "SANDBOX_TOKEN_REQUIRED");
        if (path.endsWith("/events/stream")) add(responses, "429", "동시 SSE 연결 초과", "STREAM_LIMIT");
        if (path.equals("/api/ai/chat"))
            add(responses, "429", "일일 AI 질문 또는 단시간 요청 한도", "AI_RATE_LIMIT");
        if (path.contains("{")
                || path.equals("/api/reservations")
                || path.equals("/api/walk-ins")) {
            add(responses, "404", "현재 체험에서 찾을 수 없는 대상", "NOT_FOUND");
        }
        if (method != HttpMethod.GET && !path.startsWith("/api/sandboxes")) {
            add(
                    responses,
                    "409",
                    "객실 확보·상태·요청 키 충돌",
                    path.endsWith("/check-in") ? "ROOM_NOT_READY" : "DATA_CONFLICT");
        }
    }

    private static void add(
            ApiResponses responses, String status, String description, String code) {
        var json =
                new MediaType()
                        .schema(new Schema<>().$ref("#/components/schemas/ApiError"))
                        .example(ApiErrors.body(code));
        responses.addApiResponse(
                status,
                new ApiResponse()
                        .description(description)
                        .content(new Content().addMediaType("application/json", json)));
    }
}
