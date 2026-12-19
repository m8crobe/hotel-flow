package com.hotelflow;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.Map;

@RestControllerAdvice
class ApiErrors {
    private final AiMapper audit;

    ApiErrors(AiMapper audit) {
        this.audit = audit;
    }

    static Map<String, String> body(String code) {
        String message =
                switch (code) {
                    case "SANDBOX_TOKEN_REQUIRED" -> "X-Sandbox-Token 헤더에 발급받은 토큰을 입력해 주세요.";
                    case "SANDBOX_UNAVAILABLE" -> "호텔 연결이 지연되고 있습니다. 잠시 후 다시 시도해 주세요.";
                    case "SANDBOX_INVALID_OR_EXPIRED" -> "유효하지 않거나 만료된 토큰입니다. 새 샌드박스를 생성해 주세요.";
                    case "INVALID_HOTEL_NAME" -> "호텔명은 공백을 제외하고 1~40자로 입력해 주세요.";
                    case "DATA_CONFLICT" -> "기존 배정 또는 거래와 충돌합니다. 최신 상태를 확인해 주세요.";
                    case "INVALID_INPUT" -> "필수 입력값과 요청 형식을 확인해 주세요.";
                    case "AI_QUESTION_LENGTH" -> "질문은 1~500자로 입력해 주세요.";
                    case "AI_MODEL_DENIED" -> "허용된 모델을 선택해 주세요.";
                    case "AI_PREFERENCE_CHANGED" -> "AI 설정이 변경되었습니다. 모델을 확인하고 다시 보내 주세요.";
                    case "SANDBOX_RATE_LIMIT" -> "체험 생성·초기화 한도에 도달했습니다. 1분 후 다시 시도해 주세요.";
                    case "AI_RATE_LIMIT" -> "오늘의 AI 질문 한도에 도달했습니다. 호텔명과 현재 매출은 계속 조회할 수 있습니다.";
                    case "AI_BURST_LIMIT" -> "요청이 많습니다. 잠시 후 다시 질문해 주세요.";
                    case "AX_CHANGED" -> "호텔 상태가 달라졌습니다. 비교 기준을 다시 설정해 주세요.";
                    case "AI_PENDING" -> "처리 중인 요청입니다. 잠시 후 이력을 확인해 주세요.";
                    case "AI_CREDIT_CONFIRM" -> "현재 UTC 월과 크레딧 지급 및 비용 대조 확인이 필요합니다.";
                    case "AI_PERIOD_LOCK" -> "이미 열린 주기이거나 처리 중인 비용 예약이 있습니다.";
                    case "INVALID_GUEST_NAME" -> "가상 고객명은 제어문자 없이 40자 이내로 입력해 주세요.";
                    case "INVALID_IDEMPOTENCY_KEY" -> "요청 키는 영문, 숫자, 점, 밑줄, 하이픈으로 1~100자여야 합니다.";
                    case "KEY_REUSED" -> "이미 다른 업무에 사용한 요청 키입니다. 새 키를 사용해 주세요.";
                    case "NOT_FOUND" -> "현재 체험에서 요청한 정보를 찾을 수 없습니다.";
                    case "ROOM_NOT_FOUND" -> "호실을 찾을 수 없습니다.";
                    case "NO_ROOM_AVAILABLE" -> "숙박 기간 전체에 확보할 수 있는 객실이 없습니다. 날짜나 상품을 변경해 주세요.";
                    case "ROOM_NOT_READY" -> "현재 입실 가능한 객실이 없습니다. 도착을 기록했으니 객실 준비 후 다시 시도해 주세요.";
                    case "CAPACITY_EXCEEDED" -> "투숙 인원은 1명 이상이며 객실 최대 정원을 넘을 수 없습니다.";
                    case "INVALID_PERIOD" -> "입실일부터 1~365박 범위로 퇴실일을 선택해 주세요.";
                    case "INVALID_SEARCH" -> "오늘 이후의 입실일과 1명 이상의 투숙 인원을 입력해 주세요.";
                    case "INVALID_ARRIVAL" -> "지난 날짜에 예약할 수 없습니다. 현장 방문은 오늘만 가능합니다.";
                    case "PRODUCT_REQUIRED" -> "객실 상품을 선택해 주세요.";
                    case "MEMO_TOO_LONG" -> "예약 메모는 200자 이내로 입력해 주세요.";
                    case "POLICY_IMMUTABLE" -> "예약 당시의 취소 정책은 변경할 수 없습니다.";
                    case "NON_REFUNDABLE" -> "환불 불가 상품은 예약 조건 변경이 제한됩니다.";
                    case "INVALID_BALANCE", "UNPAID" -> "결제 금액과 예약 정산 금액을 확인해 주세요.";
                    case "NOT_CONFIRMED" -> "입실 전 확정 예약에만 가능한 작업입니다.";
                    case "NOT_IN_HOUSE" -> "현재 투숙 중인 예약만 퇴실할 수 있습니다.";
                    case "NOT_ACTIVE_STAY" -> "투숙 중이며 퇴실 지연이 없는 예약만 연장하거나 이동할 수 있습니다.";
                    case "INVALID_DEPARTURE" -> "기존 퇴실일과 연장 기간을 확인해 주세요.";
                    case "EXTENSION_CONFLICT" -> "연장 기간에 다른 예약이 있거나 객실을 사용할 수 없습니다.";
                    case "LATE_CONFLICT" -> "다음 예약이나 청소 일정, 객실 상태로 인해 퇴실을 늦출 수 없습니다.";
                    case "INVALID_HOUR" -> "레이트 체크아웃은 12시, 13시, 14시 중 선택해 주세요.";
                    case "LATE_NOT_ALLOWED" -> "레이트 체크아웃은 정규 퇴실 전에 한 번만 신청할 수 있습니다.";
                    case "EXPIRED" -> "입실 보장 또는 투숙 가능 시간이 지났습니다.";
                    case "INVALID_CHECK_IN_TIME" -> "정규 입실은 15시부터, 얼리 체크인은 입실일 9시부터 15시 전까지 가능합니다.";
                    case "NOT_RECOVERABLE" -> "미복구 노쇼 예약만 새 방문으로 연결할 수 있습니다.";
                    case "INVALID_MINUTES", "JUMP_LIMIT" -> "한 번에 최대 7일(10,080분)까지 이동할 수 있습니다.";
                    case "CLOCK_REWIND" -> "현재보다 뒤의 시각을 지정해 주세요.";
                    case "EVENT_LIMIT" -> "한 번에 처리할 수 있는 사건 5,000건을 초과했습니다. 더 짧은 구간으로 나눠 주세요.";
                    case "PRESET_CAPACITY" -> "연속 이틀간 사용 가능한 정상 객실이 부족합니다.";
                    case "NO_EVENT" -> "다음 사건이 없습니다.";
                    case "INVALID_SPEED" -> "배속은 0.5, 1, 2, 3 중에서 선택해 주세요.";
                    case "INVALID_RANGE" -> "조회 시작일과 종료일을 366일 이내로 지정해 주세요.";
                    case "STREAM_LIMIT" -> "동시 연결 한도에 도달했습니다. 다른 연결을 닫고 다시 시도해 주세요.";
                    case "INVALID_CURSOR" -> "현재 샌드박스에서 받은 마지막 이벤트 ID를 확인해 주세요.";
                    case "INVALID_FILTER" -> "조회 조건이나 조회 건수 범위를 확인해 주세요.";
                    default -> "요청을 처리할 수 없습니다.";
                };
        return Map.of("code", code, "message", message);
    }

    @ExceptionHandler({
        ServletRequestBindingException.class,
        MethodArgumentTypeMismatchException.class,
        HttpMessageNotReadableException.class
    })
    ResponseEntity<Map<String, String>> invalidInput() {
        return ResponseEntity.badRequest()
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body(body("INVALID_INPUT"));
    }

    @ExceptionHandler(Problem.class)
    ResponseEntity<Map<String, String>> rejected(Problem error) {
        if ("MEMO_TOO_LONG".equals(error.getMessage())) audit.audit(null, "MEMO_TOO_LONG");
        return ResponseEntity.status(error.status)
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body(body(error.getMessage()));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Map<String, String>> conflict() {
        return ResponseEntity.status(409).body(body("DATA_CONFLICT"));
    }
}
