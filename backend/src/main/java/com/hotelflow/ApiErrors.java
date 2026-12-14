package com.hotelflow;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestControllerAdvice
class ApiErrors {
    static Map<String, String> body(String code) {
        String message =
                switch (code) {
                    case "SANDBOX_TOKEN_REQUIRED" -> "X-Sandbox-Token 헤더에 발급받은 토큰을 입력해 주세요.";
                    case "SANDBOX_INVALID_OR_EXPIRED" -> "유효하지 않거나 만료된 토큰입니다. 새 샌드박스를 생성해 주세요.";
                    case "INVALID_HOTEL_NAME" -> "호텔명은 공백을 제외하고 1~40자로 입력해 주세요.";
                    case "DATA_CONFLICT" -> "기존 배정 또는 거래와 충돌합니다. 최신 상태를 확인해 주세요.";
                    default -> "요청을 처리할 수 없습니다.";
                };
        return Map.of("code", code, "message", message);
    }

    @ExceptionHandler(Problem.class)
    ResponseEntity<Map<String, String>> rejected(Problem error) {
        return ResponseEntity.status(error.status).body(body(error.getMessage()));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Map<String, String>> conflict() {
        return ResponseEntity.status(409).body(body("DATA_CONFLICT"));
    }
}
