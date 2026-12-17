package com.hotelflow;

import static com.hotelflow.Hotel.*;
import static com.hotelflow.Problem.*;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.BiFunction;

@RestController
@RequestMapping("/api")
@SecurityRequirement(name = "sandbox")
class ReservationController {
    private final SandboxMapper boxes;
    private final BookingMapper bookings;
    private final OperationsMapper ops;
    private final BookingService service;
    private final Pricing pricing;
    private final InventoryMapper inventory;
    private final GuestEvents customer;
    private final CommandBus bus;

    ReservationController(
            SandboxMapper boxes,
            BookingMapper bookings,
            OperationsMapper ops,
            BookingService service,
            Pricing pricing,
            CommandBus bus,
            InventoryMapper inventory,
            GuestEvents customer) {
        this.inventory = inventory;
        this.customer = customer;
        this.boxes = boxes;
        this.bookings = bookings;
        this.ops = ops;
        this.service = service;
        this.pricing = pricing;
        this.bus = bus;
    }

    @GetMapping({"/rooms/availability", "/availability"})
    @Operation(summary = "숙박 기간과 총인원으로 상품·요금·잔여 객실 조회")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    List<RoomAvailability.Option> availability(
            Principal p,
            @RequestParam LocalDate arrival,
            @RequestParam LocalDate departure,
            @RequestParam int guestCount) {
        var box = found(boxes.get(p.getName()));
        return RoomAvailability.options(
                inventory,
                box,
                arrival,
                departure,
                pricing.search(box, arrival, departure, guestCount));
    }

    @GetMapping("/rooms/products")
    @Operation(summary = "수용 인원 초과 상품을 포함한 전체 객실 상품")
    List<Product> products() {
        return inventory.products();
    }

    private Reservation create(
            Principal p,
            String key,
            Request request,
            boolean walk,
            Set<GuestEvents.Option> events) {
        Set<GuestEvents.Option> options =
                events == null || events.isEmpty() ? Set.of() : EnumSet.copyOf(events);
        Object input = options.isEmpty() ? request : List.of(request, options);
        return bus.execute(
                p.getName(),
                Actor.USER,
                key,
                walk ? "WALK_IN" : "BOOK",
                null,
                input,
                Reservation.class,
                c -> customer.book(c, request, walk, options));
    }

    @PostMapping("/reservations")
    @Operation(
            summary = "사전 예약 확정과 자동 모의결제",
            description = "roomNo 생략 시 입실 시 호실을 확정합니다. events 선택 시 09시(얼리) 또는 15시부터 자동 입실합니다.")
    Reservation book(
            Principal p,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody Request request,
            @RequestParam(required = false) Set<GuestEvents.Option> events) {
        return create(p, key, request, false, events);
    }

    @PostMapping("/walk-ins")
    @Operation(summary = "오늘부터 현장 즉시 입실과 자동 모의결제")
    Reservation walkIn(
            Principal p,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody Request request,
            @RequestParam(required = false) Set<GuestEvents.Option> events) {
        return create(p, key, request, true, events);
    }

    @GetMapping("/reservations")
    @Operation(summary = "내 예약 목록")
    List<Reservation> list(Principal p) {
        return bookings.all(p.getName()).stream().filter(r -> r.actorType() == Actor.USER).toList();
    }

    @GetMapping("/reservations/{reservationNo}")
    @Operation(summary = "예약 확인")
    Reservation detail(Principal p, @PathVariable String reservationNo) {
        Reservation r = found(bookings.get(p.getName(), reservationNo));
        return found(r.actorType() == Actor.USER ? r : null);
    }

    @GetMapping("/reservations/{reservationNo}/trace")
    @Operation(summary = "예약별 주체·가상 시각·상태 변화·관련 화면 타임라인")
    List<Trace> trace(Principal p, @PathVariable String reservationNo) {
        found(bookings.get(p.getName(), reservationNo));
        return ops.trace(p.getName(), reservationNo);
    }

    @PostMapping("/reservations/{reservationNo}/preview")
    @Operation(summary = "취소 또는 변경 정산 미리보기", description = "본문을 생략하면 취소, 변경할 전체 조건을 보내면 변경 견적")
    @org.springframework.transaction.annotation.Transactional
    Effect preview(
            Principal p,
            @PathVariable String reservationNo,
            @RequestBody(required = false) Request change) {
        Sandbox box = found(boxes.lock(p.getName()));
        return service.preview(
                new Context(p.getName(), box.virtualNow(), Actor.USER, "preview"),
                detail(p, reservationNo),
                change);
    }

    private Reservation run(
            Principal p,
            String key,
            String no,
            String action,
            Object body,
            BiFunction<Context, Reservation, Reservation> command) {
        return bus.execute(
                p.getName(),
                Actor.USER,
                key,
                action,
                no,
                body,
                Reservation.class,
                c -> command.apply(c, found(bookings.get(c.s(), no))));
    }

    @PatchMapping("/reservations/{reservationNo}")
    @Operation(summary = "입실 전 예약 변경 및 차액 정산", description = "변경 후 전체 예약 조건을 전송한다.")
    Reservation change(
            Principal p,
            @RequestHeader("Idempotency-Key") String key,
            @PathVariable String reservationNo,
            @RequestBody Request request) {
        return run(
                p, key, reservationNo, "CHANGE", request, (c, r) -> service.change(c, r, request));
    }

    @PostMapping("/reservations/{reservationNo}/cancel")
    @Operation(summary = "예약 취소와 위약금·환불 정산")
    Reservation cancel(
            Principal p,
            @RequestHeader("Idempotency-Key") String key,
            @PathVariable String reservationNo) {
        return run(p, key, reservationNo, "CANCEL", null, (c, r) -> service.cancel(c, r, false));
    }

    @PostMapping("/reservations/{reservationNo}/check-in")
    @Operation(
            summary = "정규 체크인 또는 얼리 체크인",
            description = "얼리 체크인은 early=true. 객실 미준비 시 도착을 기록하고 409로 대기 안내.")
    Reservation checkIn(
            Principal p,
            @RequestHeader("Idempotency-Key") String key,
            @PathVariable String reservationNo,
            @RequestParam(defaultValue = "false") boolean early) {
        return run(
                p, key, reservationNo, "CHECK_IN", early, (c, r) -> customer.checkIn(c, r, early));
    }

    @PostMapping("/reservations/{reservationNo}/check-out")
    @Operation(summary = "실제 퇴실 처리 및 청소 생성")
    Reservation checkOut(
            Principal p,
            @RequestHeader("Idempotency-Key") String key,
            @PathVariable String reservationNo) {
        return run(p, key, reservationNo, "CHECK_OUT", null, service::checkout);
    }

    @PostMapping("/reservations/{reservationNo}/late-checkout")
    @Operation(summary = "레이트 체크아웃 신청 (12~14시 정각)")
    Reservation late(
            Principal p,
            @RequestHeader("Idempotency-Key") String key,
            @PathVariable String reservationNo,
            @RequestBody Late body) {
        return run(p, key, reservationNo, "LATE", body, (c, r) -> service.late(c, r, body.hour()));
    }

    @PostMapping("/reservations/{reservationNo}/extend")
    @Operation(summary = "같은 객실에서 숙박 연장")
    Reservation extend(
            Principal p,
            @RequestHeader("Idempotency-Key") String key,
            @PathVariable String reservationNo,
            @RequestBody Extension body) {
        return run(
                p,
                key,
                reservationNo,
                "EXTEND",
                body,
                (c, r) ->
                        service.moveOrExtend(
                                c, r, new Move(r.product(), r.roomNo(), body.departure()), true));
    }

    @PostMapping("/reservations/{reservationNo}/move")
    @Operation(summary = "투숙 중 대체 객실로 변경 및 연장·등급 변경 정산")
    Reservation move(
            Principal p,
            @RequestHeader("Idempotency-Key") String key,
            @PathVariable String reservationNo,
            @RequestBody Move body) {
        return run(
                p,
                key,
                reservationNo,
                "MOVE",
                body,
                (c, r) -> service.moveOrExtend(c, r, body, false));
    }

    @PostMapping("/reservations/{reservationNo}/recover")
    @Operation(summary = "노쇼 후 방문 시 기존 위약금 유지, 새 가용 객실로 즉시 입실 및 재정산")
    Reservation recover(
            Principal p,
            @RequestHeader("Idempotency-Key") String key,
            @PathVariable String reservationNo,
            @RequestBody Request body) {
        return run(p, key, reservationNo, "RECOVER", body, (c, r) -> service.recover(c, r, body));
    }
}
