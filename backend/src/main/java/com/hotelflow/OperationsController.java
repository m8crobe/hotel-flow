package com.hotelflow;

import static com.hotelflow.Hotel.*;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;

@RestController
@RequestMapping("/api")
@SecurityRequirement(name = "sandbox")
class OperationsController {
    private final OperationsMapper ops;
    private final BookingMapper bookings;
    private final InventoryMapper rooms;
    private final SandboxMapper boxes;
    private final HotelClock clock;
    private final CommandBus bus;

    OperationsController(
            OperationsMapper ops,
            BookingMapper bookings,
            InventoryMapper rooms,
            SandboxMapper boxes,
            HotelClock clock,
            CommandBus bus) {
        this.ops = ops;
        this.bookings = bookings;
        this.rooms = rooms;
        this.boxes = boxes;
        this.clock = clock;
        this.bus = bus;
    }

    @GetMapping("/operations/rooms")
    @Operation(summary = "객실별 점유·청소·시설·판매와 현재 확보 상태")
    List<Room> rooms(Principal p) {
        var now = boxes.get(p.getName()).virtualNow();
        return rooms.rooms(p.getName(), "", now, now.plusSeconds(1), "");
    }

    @GetMapping("/operations/calendar")
    @Operation(summary = "현재 유효한 배정 캘린더 (청소 여유 포함)")
    List<Assignment> calendar(Principal p) {
        return rooms.calendar(p.getName());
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
    @Operation(summary = "점유율·순매출·취소율 (비율 0~1)")
    Metrics metrics(Principal p) {
        return bookings.metrics(p.getName());
    }

    @GetMapping("/operations/events")
    @Operation(summary = "순번 이후 최신 업무 이벤트 최대 200건")
    List<Trace> events(Principal p, @RequestParam(defaultValue = "0") long after) {
        return ops.events(p.getName(), after);
    }

    @PostMapping("/simulation/advance")
    @Operation(summary = "가상 시간 전진 (분 단위)", description = "노쇼·지연·청소를 발생 시각 순으로 처리한다.")
    Sandbox advance(
            Principal p, @RequestHeader("Idempotency-Key") String key, @RequestBody Advance input) {
        return bus.execute(
                p.getName(),
                Actor.SYSTEM,
                key,
                "ADVANCE",
                null,
                input,
                Sandbox.class,
                c -> clock.advance(c, input.minutes()));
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
}
