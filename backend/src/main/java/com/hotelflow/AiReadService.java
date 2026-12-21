package com.hotelflow;

import static com.hotelflow.Problem.*;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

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
    private final OperationsMapper operations;
    private final BookingService bookingService;

    AiReadService(
            SandboxMapper boxes,
            BookingMapper bookings,
            DashboardMapper dashboard,
            Pricing pricing,
            AiMapper ai,
            InventoryMapper inventory,
            OperationsMapper operations,
            BookingService bookingService) {
        this.bookingService = bookingService;
        this.boxes = boxes;
        this.bookings = bookings;
        this.dashboard = dashboard;
        this.pricing = pricing;
        this.ai = ai;
        this.inventory = inventory;
        this.operations = operations;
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
            long totalNetRevenueKrw,
            long totalNetReceiptsKrw,
            long totalFeesKrw,
            long todayBookedKrw) {}

    record Staff(
            int staffId, String role, String status, Integer room, LocalDateTime availableAt) {}

    record CleaningJob(
            int room,
            Integer staffId,
            String status,
            int priority,
            int minutes,
            LocalDateTime queuedAt,
            LocalDateTime expectedStart,
            LocalDateTime expectedEnd) {}

    record Alert(int room, String code) {}

    record Overview(
            Hotel.Metrics metrics,
            Dashboard.Workload workload,
            long readyNow,
            String simState,
            double simSpeed,
            List<AiMapper.BookingTotals> bookingsByActor,
            List<Staff> staff,
            DashboardMapper.Coverage coverage,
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
                        box.simState(),
                        box.simSpeed(),
                        ai.bookingTotals(s),
                        staff(s),
                        dashboard.coverage(s),
                        ai.revenue(s, box.virtualNow())));
    }

    private List<Staff> staff(String sandbox) {
        return dashboard.staff(sandbox).stream()
                .map(v -> new Staff(v.staffId(), v.role(), v.status(), v.roomNo(), v.availableAt()))
                .toList();
    }

    // A small, typed set of projections. Never serialize a raw stay, payment or event.
    List<?> operations(SandboxContext context, String view, LocalDate day, int room) {
        String s = context.id();
        var today = found(boxes.get(s)).virtualNow().toLocalDate();
        require(
                day != null
                        && !day.isBefore(today.minusYears(1))
                        && !day.isAfter(today.plusYears(1))
                        && (room == 0
                                || inventory
                                        .rooms(
                                                s,
                                                "",
                                                day.atStartOfDay(),
                                                day.atStartOfDay().plusSeconds(1),
                                                "")
                                        .stream()
                                        .anyMatch(r -> r.roomNo() == room)),
                "AI_TOOL_ARGUMENT");
        if (Set.of("STAFF", "CLEANING", "ALERTS").contains(view))
            require(day.equals(today), "AI_TOOL_ARGUMENT");
        return switch (view) {
            case "STAYS" -> {
                require(!day.isBefore(today), "AI_TOOL_ARGUMENT");
                yield ai.stays(s, day, today, room);
            }
            case "STAFF" ->
                    staff(s).stream()
                            .filter(v -> room == 0 || Objects.equals(room, v.room()))
                            .toList();
            case "CLEANING" ->
                    operations.tasks(s).stream()
                            .filter(t -> room == 0 || t.roomNo() == room)
                            .map(
                                    t ->
                                            new CleaningJob(
                                                    t.roomNo(),
                                                    t.staffId(),
                                                    t.status(),
                                                    t.priority(),
                                                    t.minutes(),
                                                    t.queuedAt(),
                                                    t.expectedStart(),
                                                    t.expectedEnd()))
                            .toList();
            case "ALERTS" ->
                    dashboard.alerts(s).stream()
                            .filter(v -> room == 0 || v.roomNo() == room)
                            .map(v -> new Alert(v.roomNo(), v.code()))
                            .toList();
            case "FORECAST" -> {
                require(room == 0 && !day.isBefore(today), "AI_TOOL_ARGUMENT");
                yield dashboard.forecast(s, day, day);
            }
            case "PAYMENTS" -> {
                require(!day.isAfter(today), "AI_TOOL_ARGUMENT");
                yield ai.paymentTotals(s, day, room);
            }
            case "EVENTS" -> {
                require(room == 0 && !day.isAfter(today), "AI_TOOL_ARGUMENT");
                yield ai.latestEvents(s, day);
            }
            default -> throw new Problem(400, "AI_TOOL_ARGUMENT");
        };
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

    List<AiMapper.Itinerary> search(
            SandboxContext context,
            String actor,
            String product,
            String status,
            String by,
            LocalDate start,
            LocalDate end) {
        require(
                Set.of("USER", "VIRTUAL_GUEST", "ALL").contains(actor)
                        && (status.equals("ALL")
                                || Arrays.stream(Hotel.Status.values())
                                        .anyMatch(value -> value.name().equals(status)))
                        && (product.equals("ALL")
                                || inventory.products().stream()
                                        .anyMatch(
                                                p ->
                                                        p.code().equals(product)
                                                                || p.name().equals(product)))
                        && Set.of("ARRIVAL", "DEPARTURE", "BOOKED", "STAY", "ALL").contains(by)
                        && !end.isBefore(start)
                        && ChronoUnit.DAYS.between(start, end) < 366,
                "AI_TOOL_ARGUMENT");
        return ai.itineraries(context.id(), "", actor, product, status, by, start, end);
    }

    record SelectedBooking(
            @JsonUnwrapped AiMapper.Itinerary stay,
            Long cancellationPenaltyKrw,
            Long cancellationRefundKrw) {}

    SelectedBooking selectedBooking(SandboxContext context, String no) {
        String s = context.id();
        var now = found(boxes.get(s)).virtualNow();
        var day = now.toLocalDate();
        var rows = ai.itineraries(s, no, "ALL", "ALL", "ALL", "ALL", day, day);
        if (rows.isEmpty()) return null;
        var stay = rows.getFirst();
        if (!stay.status().equals("CONFIRMED")) return new SelectedBooking(stay, null, null);
        var preview =
                bookingService.preview(
                        new Hotel.Context(s, now, Hotel.Actor.SYSTEM, ""),
                        bookings.get(s, no),
                        null);
        return new SelectedBooking(stay, preview.penalty(), preview.refund());
    }

    record FactSnapshot(Hotel.Sandbox box, Period sales, SelectedBooking selected) {}

    FactSnapshot facts(SandboxContext context, AiConversation conversation) {
        var box = found(boxes.get(context.id()));
        var span = conversation.sales();
        return span != null
                ? new FactSnapshot(box, statistics(context, span.from(), span.to()), null)
                : new FactSnapshot(box, null, selectedBooking(context, conversation.booking()));
    }

    record Extreme(LocalDate date, long revenue) {}

    record Monthly(
            String month,
            long revenue,
            long reservations,
            long cancelled,
            long noShows,
            double occupancyRate,
            java.math.BigDecimal revenueSharePct) {
        static Monthly aggregate(YearMonth month, List<Dashboard.PeriodStats> rows, long total) {
            long revenue = rows.stream().mapToLong(Dashboard.PeriodStats::revenue).sum();
            return new Monthly(
                    month.toString(),
                    revenue,
                    rows.stream().mapToLong(Dashboard.PeriodStats::reservations).sum(),
                    rows.stream().mapToLong(Dashboard.PeriodStats::cancelled).sum(),
                    rows.stream().mapToLong(Dashboard.PeriodStats::noShows).sum(),
                    Math.round(
                                    rows.stream()
                                                    .mapToDouble(
                                                            Dashboard.PeriodStats::occupancyRate)
                                                    .average()
                                                    .orElseThrow()
                                            * 10000)
                            / 10000.0,
                    RevenueComparison.share(revenue, total));
        }
    }

    // Keep the interval in the response even when no observation is available.
    // Unknown totals must never enter the grounding check as a measured zero.
    @com.fasterxml.jackson.annotation.JsonInclude(
            com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    record Period(
            LocalDate from,
            LocalDate to,
            DashboardMapper.Coverage coverage,
            @JsonUnwrapped PeriodTotals totals) {
        Long revenue() {
            return totals == null ? null : totals.revenue();
        }
    }

    record PeriodTotals(
            long revenue,
            long periodGrossRevenueKrw,
            long periodRefundKrw,
            long periodNetReceiptsKrw,
            long periodFeesKrw,
            long soldNights,
            Long adrKrw,
            @JsonUnwrapped Revenue sales,
            long reservations,
            long cancelled,
            long noShows,
            double averageOccupancy,
            double cancellationRate,
            Extreme highest,
            Extreme lowest,
            List<Monthly> monthly,
            long averageDailyNetKrw,
            @com.fasterxml.jackson.annotation.JsonInclude(
                    com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            RevenueComparison dailyComparison) {}

    Period statistics(SandboxContext context, LocalDate from, LocalDate to) {
        String id = context.id();
        var now = found(boxes.get(id)).virtualNow();
        require(
                from.getYear() > 0
                        && !from.isAfter(to)
                        && ChronoUnit.DAYS.between(from, to) < 366
                        && !to.isAfter(now.toLocalDate()),
                "AI_TOOL_ARGUMENT");
        var coverage = dashboard.coverage(id);
        if (to.isBefore(coverage.from())) return new Period(from, to, coverage, null);
        LocalDate first = from.isBefore(coverage.from()) ? coverage.from() : from;
        var days = dashboard.daily(id, first, to);
        long reservations = 0, cancelled = 0, noShows = 0, gross = 0, refunds = 0;
        double occupancy = 0;
        Extreme high = null, low = null;
        for (var day : days) {
            gross += day.payments();
            refunds += day.refunds();
            reservations += day.reservations();
            cancelled += day.cancelled();
            noShows += day.noShows();
            occupancy += day.occupancyRate();
            // An unfinished business day should not become the lowest day by default.
            if (day.date().equals(now.toLocalDate())) continue;
            if (high == null || day.revenue() > high.revenue())
                high = new Extreme(day.date(), day.revenue());
            if (low == null || day.revenue() < low.revenue())
                low = new Extreme(day.date(), day.revenue());
        }
        long net = days.stream().mapToLong(Dashboard.PeriodStats::revenue).sum();
        long sold = days.stream().mapToLong(Dashboard.PeriodStats::soldNights).sum();
        // At most 366 daily rows in-process. Send monthly rows only across month boundaries.
        var monthly =
                YearMonth.from(first).equals(YearMonth.from(to))
                        ? List.<Monthly>of()
                        : days.stream()
                                .collect(
                                        Collectors.groupingBy(
                                                d -> YearMonth.from(d.date()),
                                                TreeMap::new,
                                                Collectors.toList()))
                                .entrySet()
                                .stream()
                                .map(e -> Monthly.aggregate(e.getKey(), e.getValue(), net))
                                .toList();
        var comparison = days.size() == 2 && first.equals(from)
                ? RevenueComparison.compare(
                        RevenueComparison.Window.day(days.getFirst()),
                        RevenueComparison.Window.day(days.getLast()))
                : null;
        return new Period(
                from,
                to,
                coverage,
                new PeriodTotals(
                        net,
                        gross,
                        refunds,
                        gross - refunds,
                        days.stream().mapToLong(Dashboard.PeriodStats::feeRevenue).sum(),
                        sold,
                        sold == 0 ? null : RevenueComparison.average(net, sold),
                        ai.revenue(id, now),
                        reservations,
                        cancelled,
                        noShows,
                        occupancy / days.size(),
                        reservations == 0 ? 0 : (double) cancelled / reservations,
                        high,
                        low,
                        monthly,
                        RevenueComparison.average(net, days.size()),
                        comparison));
    }

    record BookingDetails(String text, String reference) {}

    BookingDetails bookingDetails(
            SandboxContext context,
            AiBookingQuestion question,
            AiSafety safety,
            AiConversation conversation) {
        String sandbox = context.id();
        String no = safety.reservation(question.input());
        Integer room = question.roomNumber();
        if (no == null && room == null && !question.latest() && conversation.screen() != null)
            room = conversation.screen().room();
        if (no == null && room != null) {
            no = ai.occupiedReservation(sandbox, room);
            if (no == null) return new BookingDetails(room + "호에는 현재 투숙 중인 고객이 없습니다.", null);
        }
        if (no == null && question.latest()) {
            no = ai.latestReservation(sandbox, AiDialogue.bookingActor(question.input()));
            if (no == null) return new BookingDetails("현재 호텔에서 해당 조건에 맞는 예약을 찾지 못했습니다.", null);
        }
        if (no == null) no = conversation.booking();
        if (no == null) return new BookingDetails("확인할 예약번호나 현재 투숙 중인 호실을 알려 주세요.", null);
        var booking = bookings.get(sandbox, no);
        return new BookingDetails(question.describe(booking), booking == null ? null : no);
    }

    Hotel.Policy policy(SandboxContext context, String no) {
        return found(bookings.get(context.id(), no)).policy();
    }

    List<AiMapper.TraceStep> trace(SandboxContext context, String no) {
        require(no != null && no.matches("R[0-9]{6,12}"), "AI_TOOL_ARGUMENT");
        return ai.trace(context.id(), no);
    }
}
