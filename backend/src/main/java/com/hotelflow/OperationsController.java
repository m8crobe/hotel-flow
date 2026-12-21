package com.hotelflow;

import static com.hotelflow.Dashboard.*;
import static com.hotelflow.Hotel.*;
import static com.hotelflow.Problem.*;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

@RestController
@RequestMapping("/api")
@SecurityRequirement(name = "sandbox")
class OperationsController {
    private final DashboardMapper dashboard;
    private final OperationsMapper ops;
    private final BookingMapper bookings;
    private final InventoryMapper rooms;
    private final SandboxMapper boxes;
    private final HotelClock clock;
    private final CommandBus bus;

    OperationsController(
            DashboardMapper dashboard,
            OperationsMapper ops,
            BookingMapper bookings,
            InventoryMapper rooms,
            SandboxMapper boxes,
            HotelClock clock,
            CommandBus bus) {
        this.dashboard = dashboard;
        this.ops = ops;
        this.bookings = bookings;
        this.rooms = rooms;
        this.boxes = boxes;
        this.clock = clock;
        this.bus = bus;
    }

    @GetMapping("/operations/summary")
    @Operation(
            summary = "현재 호텔 지표, 오늘 입퇴실과 작업량, 미해결 경보",
            description = "예정 건수는 미처리 예약 기준이고 노쇼는 누적, 무단 지연은 현재 재실 기준입니다.")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Summary summary(Principal p) {
        String s = p.getName();
        var now = found(boxes.get(s)).virtualNow();
        return new Summary(
                now,
                bookings.metrics(s),
                dashboard.workload(s, now.toLocalDate()),
                dashboard.alerts(s));
    }

    @GetMapping("/operations/room-board")
    @Operation(summary = "현재부터 1박 기준 상품별 공실·미배정 확보분·즉시 판매 수량과 호실 확정 배정")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    RoomAvailability.Board roomBoard(Principal p) {
        return RoomAvailability.board(rooms, found(boxes.get(p.getName())));
    }

    @GetMapping("/operations/rooms")
    @Operation(
            summary = "층·등급별 객실 점유·청소·시설·판매와 확보 상태",
            description = "층은 1부터, 등급은 STD, DLX, FAM, STE, PRE 중 선택합니다.")
    List<Room> rooms(
            Principal p,
            @RequestParam(required = false) Integer floor,
            @RequestParam(required = false) String grade) {
        require(floor == null || floor > 0, "INVALID_FILTER");
        var now = found(boxes.get(p.getName())).virtualNow();
        return rooms.rooms(p.getName(), "", now, now.plusSeconds(1), "").stream()
                .filter(r -> floor == null || r.floor() == floor)
                .filter(r -> grade == null || r.grade().equals(grade))
                .toList();
    }

    private void checkPeriod(LocalDate from, LocalDate to) {
        require(
                from != null
                        && to != null
                        && !to.isBefore(from)
                        && ChronoUnit.DAYS.between(from, to) < 366
                        && from.getYear() >= 1
                        && to.getYear() <= 9999,
                "INVALID_RANGE");
    }

    @GetMapping("/operations/calendar")
    @Operation(
            summary = "유효한 배정 캘린더 (임시 확보 및 청소 여유 포함)",
            description = "from과 to는 양끝 포함, 최대 366일입니다. 둘 다 생략하면 전체 활성 배정입니다.")
    List<Assignment> calendar(
            Principal p,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to) {
        if (from == null && to == null) return rooms.calendar(p.getName());
        checkPeriod(from, to);
        return rooms.assignments(p.getName(), from.atStartOfDay(), to.plusDays(1).atStartOfDay());
    }

    @GetMapping("/operations/reservations")
    @Operation(
            summary = "예약·투숙 현황 조회",
            description =
                    "actorType은 USER 또는 VIRTUAL_GUEST입니다. ARRIVAL·DEPARTURE의 date 기본값은 가상 오늘입니다."
                            + " limit은 1~200입니다.")
    List<Stay> reservations(
            Principal p,
            @RequestParam(required = false) Actor actorType,
            @RequestParam(required = false) Status status,
            @RequestParam(defaultValue = "ALL") View view,
            @RequestParam(required = false) LocalDate date,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        require(
                actorType == null || actorType == Actor.USER || actorType == Actor.VIRTUAL_GUEST,
                "INVALID_FILTER");
        require(limit > 0 && limit <= 200 && offset >= 0, "INVALID_FILTER");
        require(date == null || view == View.ARRIVAL || view == View.DEPARTURE, "INVALID_FILTER");
        if (date == null) date = found(boxes.get(p.getName())).virtualNow().toLocalDate();
        checkPeriod(date, date);
        return dashboard.stays(p.getName(), actorType, status, view, date, limit, offset);
    }

    @GetMapping("/operations/staff")
    @Operation(summary = "가상 프런트·청소 직원의 담당 작업과 예상 가용 시각")
    List<Staff> staff(Principal p) {
        return dashboard.staff(p.getName());
    }

    @GetMapping({"/operations/statistics", "/operations/daily"})
    @Operation(
            summary = "일·월·분기·연도별 점유율, 결제·환불·객실 매출, 예약·취소·노쇼",
            description =
                    "서울 기준 양끝 포함 최대 366일, 기본 오늘. 과거 점유율은 자정 직전, 오늘은 현재 시점입니다. 객실 매출은 숙박일, 결제·환불은 거래일, 취소율은 예약 생성일"
                            + " 기준입니다. 노쇼는 확정일 기준입니다.")
    List<PeriodStats> statistics(
            Principal p,
            @RequestParam(defaultValue = "DAILY") Granularity granularity,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to) {
        var today = found(boxes.get(p.getName())).virtualNow().toLocalDate();
        if (to == null) to = today;
        if (from == null) from = to;
        checkPeriod(from, to);
        require(!to.isAfter(today), "INVALID_RANGE");
        return dashboard.statistics(p.getName(), from, to, granularity.pattern);
    }

    @GetMapping("/operations/forecast")
    @Operation(summary = "오늘부터 7일간 숙박일별 미마감 객실 수와 예약 잔액")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    List<Forecast> forecast(Principal p) {
        var today = found(boxes.get(p.getName())).virtualNow().toLocalDate();
        return dashboard.forecast(p.getName(), today, today.plusDays(6));
    }

    @GetMapping("/operations/cleaning")
    @Operation(summary = "청소 대기열 및 진행 중 작업")
    List<Task> cleaning(Principal p) {
        return ops.tasks(p.getName());
    }

    @GetMapping("/operations/ledger")
    @Operation(summary = "모의결제와 환불 원장")
    List<Payment> ledger(Principal p) {
        return bookings.ledger(p.getName());
    }

    @GetMapping("/operations/metrics")
    @Operation(summary = "점유율·객실 매출·취소율 (비율 0~1)")
    Metrics metrics(Principal p) {
        return bookings.metrics(p.getName());
    }

    @GetMapping("/operations/events")
    @Operation(summary = "순번 이후 최신 업무 이벤트 최대 200건")
    List<Trace> events(
            Principal p,
            @RequestParam(defaultValue = "0") long after,
            @RequestParam(required = false) Actor actorType) {
        require(after >= 0, "INVALID_FILTER");
        return ops.eventsByActor(p.getName(), after, actorType);
    }

    @PostMapping("/operations/rooms/{roomNo}/facility")
    @Operation(summary = "시설 고장 또는 복구 이벤트 주입")
    Room facility(
            Principal p,
            @RequestHeader("Idempotency-Key") String key,
            @PathVariable int roomNo,
            @RequestParam boolean broken) {
        return bus.execute(
                p.getName(),
                Actor.SYSTEM,
                key,
                "FACILITY",
                null,
                List.of(roomNo, broken),
                Room.class,
                c -> clock.facility(c, roomNo, broken));
    }

    @GetMapping("/operations/schedule")
    @Operation(summary = "기간별 활성 배정과 미퇴실 지연 객실의 운영 상태")
    List<Slot> schedule(Principal p, @RequestParam LocalDate from, @RequestParam LocalDate to) {
        checkPeriod(from, to);
        return dashboard.schedule(p.getName(), from, to);
    }

    @GetMapping("/operations/reservations/{reservationNo}")
    @Operation(summary = "운영용 예약 상세 (성명·메모 제외)")
    Stay stay(Principal p, @PathVariable String reservationNo) {
        return found(dashboard.stay(p.getName(), reservationNo));
    }

    @GetMapping("/operations/cleaning/completed")
    @Operation(summary = "최근 청소 완료 100건")
    List<Task> completed(Principal p) {
        return dashboard.completed(p.getName());
    }

    @GetMapping("/operations/penalties")
    @Operation(summary = "변경·취소·노쇼 정산에 포함된 위약금 (객실 매출에서 제외)")
    List<Payment> penalties(Principal p) {
        return dashboard.penalties(p.getName());
    }
}
