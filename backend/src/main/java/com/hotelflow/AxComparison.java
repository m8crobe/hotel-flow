package com.hotelflow;

import static com.hotelflow.Problem.*;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@RestController
@SecurityRequirement(name = "sandbox")
class AxComparison {
    enum Scenario {
        A,
        B,
        C,
        D
    }

    record Selection(Scenario scenario, String reservationNo, String version) {}

    record Frame(
            String seed,
            LocalDateTime virtualAt,
            String version,
            String question,
            List<AiAnalysisResponse.Source> sources,
            @JsonIgnore AiReadService.Snapshot base,
            @JsonIgnore HotelAiReadTools tools) {
        String localSummary() {
            var primary = sources.get(1);
            JsonNode rows = primary.data();
            JsonNode related = sources.get(2).data();
            return switch (primary.tool()) {
                case "getCleaningBottleneckAnalysis" -> {
                    var risks = rows.path("preparation");
                    if (risks.isEmpty()) yield "오늘 15시 입실 예정 중 현재 청소 지연이 예상되는 객실은 없습니다.";
                    yield "15시 준비 위험 "
                            + risks.valueStream()
                                    .map(
                                            r ->
                                                    r.path("room").asInt()
                                                            + "호 · "
                                                            + r.path("cause").asText())
                                    .collect(Collectors.joining(", "));
                }
                case "getOverdueCheckouts" -> {
                    if (rows.isEmpty())
                        yield "무단 퇴실 지연은 없으며 청소 대기는 " + related.path("waiting").asInt() + "실입니다.";
                    String pending =
                            rows.valueStream()
                                    .map(
                                            r ->
                                                    r.path("room").asInt()
                                                            + "호 ("
                                                            + (r.hasNonNull("nextArrival")
                                                                    ? "다음 입실 "
                                                                            + r.path("nextArrival")
                                                                                    .asText()
                                                                    : "후속 예약 없음")
                                                            + ")")
                                    .collect(Collectors.joining(", "));
                    yield pending
                            + "은 퇴실 후 청소를 시작합니다. 현재 청소 대기는 "
                            + related.path("waiting").asInt()
                            + "실입니다.";
                }
                case "getRoomAvailability" -> {
                    String rooms =
                            rows.valueStream()
                                    .flatMap(r -> r.path("readyRooms").valueStream())
                                    .map(r -> r.asInt() + "호")
                                    .collect(Collectors.joining(", "));
                    int remaining =
                            related.valueStream().mapToInt(r -> r.path("available").asInt()).sum();
                    yield "2인 1박 즉시 입실 "
                            + (rooms.isEmpty() ? "불가" : rooms)
                            + ". 내일은 "
                            + (remaining == 0 ? "만실입니다." : remaining + "실 예약 가능합니다.");
                }
                default ->
                        "예약 처리 이력 "
                                + rows.size()
                                + "단계입니다. "
                                + (related.path("refundable").asBoolean()
                                        ? "입실 전날 "
                                                + related.path("cutoffHour").asInt()
                                                + "시부터 취소 시 첫 박의 "
                                                + related.path("penaltyPct").asInt()
                                                + "%를 공제하고 노쇼 시 첫 박을 공제합니다."
                                        : "취소 및 노쇼 시 객실료 전액을 보존합니다.");
            };
        }
    }

    private final AiReadService reads;
    private final SandboxMapper boxes;
    private final PolicySearchService policies;
    private final ObjectMapper json;
    private final History history;

    AxComparison(
            AiReadService reads,
            SandboxMapper boxes,
            PolicySearchService policies,
            ObjectMapper json,
            History history) {
        this.reads = reads;
        this.boxes = boxes;
        this.policies = policies;
        this.json = json;
        this.history = history;
    }

    // Rebuild from the database on AI submission. No client evidence or open transaction
    // crosses the model boundary. Serialize the 64-bit seed as a string for JavaScript.
    @GetMapping("/api/operations/comparison")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Frame capture(
            Principal user,
            @RequestParam Scenario scenario,
            @RequestParam(required = false) String reservationNo) {
        require(scenario != null, "INVALID_INPUT");
        String s = user.getName();
        var box = found(boxes.get(s));
        check("PAUSED".equals(box.simState()), "AX_CHANGED");
        var context = new SandboxContext(s);
        var base = reads.summary(context);
        var tools = new HotelAiReadTools(context, reads, policies, base, reservationNo, json);
        tools.getOperationsSummary();
        var today = base.virtualAt().toLocalDate();
        String question =
                switch (scenario) {
                    case A -> {
                        tools.getCleaningBottleneckAnalysis();
                        tools.getOverdueCheckouts();
                        yield "오늘 15시 입실 예정 객실의 청소 지연 위험과 원인을 알려줘.";
                    }
                    case B -> {
                        tools.getOverdueCheckouts();
                        tools.getCleaningBottleneckAnalysis();
                        yield "무단 퇴실 지연 객실과 다음 예약 및 청소 대기열 영향을 분석해 줘.";
                    }
                    case C -> {
                        tools.getRoomAvailability(
                                today.toString(), today.plusDays(1).toString(), 2);
                        tools.getTomorrowCapacityCheck(2);
                        yield "현재 2인 1박 즉시 입실 가능 객실과 내일 만실 여부 및 잔여 수량을 알려줘.";
                    }
                    case D -> {
                        require(
                                reservationNo != null && reservationNo.matches("R[0-9]{6,12}"),
                                "INVALID_INPUT");
                        tools.getReservationProcessTrace(reservationNo);
                        tools.addPolicy(reservationNo);
                        tools.searchHotelPolicies("취소 노쇼", 1, 2);
                        yield reservationNo + " 예약의 전체 처리 단계와 취소 및 노쇼 정책을 알려줘.";
                    }
                };
        var sources = tools.sources();
        String version =
                History.hash(
                        history.encode(
                                List.of(box, boxes.eventRevision(s), scenario, question, sources)));
        return new Frame(
                Long.toString(box.seed()),
                base.virtualAt(),
                version,
                question,
                sources,
                base,
                tools);
    }
}
