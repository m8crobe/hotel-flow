package com.hotelflow;

import static com.hotelflow.Problem.*;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

record SandboxContext(String id) {}

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class AiReadService {
    private final SandboxMapper boxes;
    private final BookingMapper bookings;
    private final DashboardMapper dashboard;
    private final Pricing pricing;
    private final AiMapper ai;
    private final InventoryMapper inventory;

    AiReadService(
            SandboxMapper boxes,
            BookingMapper bookings,
            DashboardMapper dashboard,
            Pricing pricing,
            AiMapper ai,
            InventoryMapper inventory) {
        this.boxes = boxes;
        this.bookings = bookings;
        this.dashboard = dashboard;
        this.pricing = pricing;
        this.ai = ai;
        this.inventory = inventory;
    }

    // Bind each callback to its own read-only snapshot. DES can advance between rounds.
    void inSnapshot(SandboxContext context, java.util.function.Consumer<LocalDateTime> query) {
        query.accept(found(boxes.get(context.id())).virtualNow());
    }

    record Revenue(
            long todayNetRevenueKrw,
            long monthNetRevenueKrw,
            long totalGrossRevenueKrw,
            long totalRefundKrw,
            long totalNetRevenueKrw) {}

    record Overview(
            Hotel.Metrics metrics,
            Dashboard.Workload workload,
            long readyNow,
            @JsonUnwrapped Revenue sales) {}

    record Snapshot(String hotelName, LocalDateTime virtualAt, Overview overview) {}

    Snapshot summary(SandboxContext context) {
        String s = context.id();
        var box = found(boxes.get(s));
        LocalDate day = box.virtualNow().toLocalDate();
        long ready =
                pricing.search(box, day, day.plusDays(1), 1).stream()
                        .mapToLong(Hotel.Offer::readyNow)
                        .sum();
        return new Snapshot(
                box.hotelName(),
                box.virtualNow(),
                new Overview(
                        bookings.metrics(s),
                        dashboard.workload(s, day),
                        ready,
                        ai.revenue(s, box.virtualNow())));
    }

    record Capacity(
            String product,
            String name,
            int standardOccupancy,
            int maxOccupancy,
            long available,
            long readyNow,
            long secured,
            long stopped,
            long priceKrw,
            List<Integer> readyRooms) {}

    List<Capacity> capacity(
            SandboxContext context, LocalDate arrival, LocalDate departure, int guestCount) {
        Hotel.Sandbox box = found(boxes.get(context.id()));
        require(
                guestCount >= 1
                        && guestCount <= 4
                        && arrival != null
                        && departure != null
                        && !arrival.isBefore(box.virtualNow().toLocalDate())
                        && !arrival.isAfter(box.virtualNow().toLocalDate().plusYears(1))
                        && departure.isAfter(arrival)
                        && ChronoUnit.DAYS.between(arrival, departure) <= 31,
                "AI_TOOL_ARGUMENT");
        return pricing.search(box, arrival, departure, guestCount).stream()
                .map(
                        o ->
                                new Capacity(
                                        o.product().code(),
                                        o.product().name(),
                                        o.product().standardOccupancy(),
                                        o.product().maxOccupancy(),
                                        o.available(),
                                        arrival.equals(box.virtualNow().toLocalDate())
                                                ? o.readyNow()
                                                : 0,
                                        o.secured(),
                                        o.stopped(),
                                        o.quote().total(),
                                        arrival.equals(box.virtualNow().toLocalDate())
                                                ? pricing.readyRooms(box, departure, o)
                                                : List.of()))
                .toList();
    }

    record RoomStatus(
            int room,
            String product,
            String name,
            String occupancy,
            String cleaning,
            String facility,
            String sale,
            boolean immediate) {}

    List<RoomStatus> roomStatus(SandboxContext context) {
        var box = found(boxes.get(context.id()));
        Map<String, String> names = new HashMap<>();
        for (var product : inventory.products()) names.put(product.code(), product.name());
        return RoomAvailability.board(inventory, box).rooms().stream()
                .map(
                        card -> {
                            var r = card.room();
                            return new RoomStatus(
                                    r.roomNo(),
                                    r.product(),
                                    names.get(r.product()),
                                    r.occupancyStatus(),
                                    r.cleaningStatus(),
                                    r.facilityStatus(),
                                    r.saleStatus(),
                                    card.immediate());
                        })
                .toList();
    }

    List<AiRoomService.Rate> firstStay(
            SandboxContext context, String product, LocalDate from, int guestCount, int nights) {
        var box = found(boxes.get(context.id()));
        var today = box.virtualNow().toLocalDate();
        require(
                from != null
                        && !from.isBefore(today)
                        && !from.isAfter(today.plusYears(1))
                        && guestCount >= 1
                        && guestCount <= 4
                        && nights >= 1
                        && nights <= 31,
                "AI_TOOL_ARGUMENT");
        var chosen =
                pricing.search(box, from, from.plusDays(nights), guestCount).stream()
                        .filter(o -> o.product().code().equals(product))
                        .findFirst();
        require(chosen.isPresent(), "AI_TOOL_ARGUMENT");
        return AiRoomService.firstRates(
                inventory,
                pricing,
                box,
                List.of(chosen.get()),
                new AiRoomQuestion.Stay(from, guestCount, nights, false));
    }

    record Overdue(int room, LocalDateTime dueAt, boolean readyDelayed, LocalDate nextArrival) {}

    List<Overdue> overdue(SandboxContext context) {
        return ai.overdue(context.id());
    }

    record Cleaning(
            long waiting,
            long inProgress,
            double averageWaitMinutes,
            long availableStaff,
            long delayedRooms,
            List<AiMapper.Preparation> preparation) {}

    Cleaning cleaning(SandboxContext context) {
        String s = context.id();
        var now = found(boxes.get(s)).virtualNow();
        var day = now.toLocalDate();
        var w = dashboard.workload(s, day);
        long available =
                dashboard.staff(s).stream()
                        .filter(a -> a.role().equals("HOUSEKEEPING") && a.status().equals("IDLE"))
                        .count();
        long risks =
                dashboard.alerts(s).stream()
                        .filter(a -> Set.of("CLEANING_DELAYED", "READY_DELAYED").contains(a.code()))
                        .map(Dashboard.Alert::roomNo)
                        .distinct()
                        .count();
        return new Cleaning(
                w.waiting(),
                w.inProgress(),
                w.averageCleaningWaitMinutes(),
                available,
                risks,
                ai.preparation(s, day, now, day.atTime(15, 0)));
    }

    record Period(
            LocalDate from,
            LocalDate to,
            long revenue,
            long periodGrossRevenueKrw,
            long periodRefundKrw,
            @JsonUnwrapped Revenue sales,
            long reservations,
            long cancelled,
            double averageOccupancy,
            double cancellationRate) {}

    Period statistics(SandboxContext context, LocalDate from, LocalDate to) {
        var now = found(boxes.get(context.id())).virtualNow();
        require(
                !from.isAfter(to)
                        && ChronoUnit.DAYS.between(from, to) < 31
                        && !to.isAfter(now.toLocalDate()),
                "AI_TOOL_ARGUMENT");
        var days = dashboard.daily(context.id(), from, to);
        long reservations = days.stream().mapToLong(Dashboard.PeriodStats::reservations).sum();
        long cancelled = days.stream().mapToLong(Dashboard.PeriodStats::cancelled).sum();
        return new Period(
                from,
                to,
                days.stream().mapToLong(Dashboard.PeriodStats::revenue).sum(),
                days.stream().mapToLong(Dashboard.PeriodStats::payments).sum(),
                days.stream().mapToLong(Dashboard.PeriodStats::refunds).sum(),
                ai.revenue(context.id(), now),
                reservations,
                cancelled,
                days.stream().mapToDouble(Dashboard.PeriodStats::occupancyRate).average().orElse(0),
                reservations == 0 ? 0 : (double) cancelled / reservations);
    }

    String bookingDetails(
            SandboxContext context,
            AiBookingQuestion question,
            AiSafety safety,
            List<AiMapper.Turn> history) {
        String sandbox = context.id();
        String no = safety.reservation(question.input());
        Integer room = question.roomNumber();
        if (no == null && room != null) {
            no = ai.occupiedReservation(sandbox, room);
            if (no == null) return room + "호에는 현재 투숙 중인 고객이 없습니다.";
        }
        if (no == null && question.latest()) {
            no = ai.latestUserReservation(sandbox);
            if (no == null) return "이 호텔에서 직접 만든 예약이 없습니다.";
        }
        if (no == null && !history.isEmpty()) no = safety.reservation(history.getLast().question());
        if (no == null) return "확인할 예약번호나 현재 투숙 중인 호실을 알려 주세요.";
        return question.describe(bookings.get(sandbox, no));
    }

    Hotel.Policy policy(SandboxContext context, String no) {
        return found(bookings.get(context.id(), no)).policy();
    }

    List<AiMapper.TraceStep> trace(SandboxContext context, String no) {
        require(no != null && no.matches("R[0-9]{6,12}"), "AI_TOOL_ARGUMENT");
        return ai.trace(context.id(), no);
    }
}
