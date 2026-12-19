package com.hotelflow;

import static com.hotelflow.History.state;
import static com.hotelflow.Hotel.*;
import static com.hotelflow.Problem.*;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

@Service
@Transactional(propagation = Propagation.MANDATORY, noRollbackFor = Problem.class)
class BookingService {
    private final SandboxMapper boxes;
    private final BookingMapper bookings;
    private final InventoryMapper inventory;
    private final OperationsMapper ops;
    private final History history;
    private final Pricing pricing;
    private final Housekeeping housekeeping;

    BookingService(
            SandboxMapper boxes,
            BookingMapper bookings,
            InventoryMapper inventory,
            OperationsMapper ops,
            History history,
            Pricing pricing,
            Housekeeping housekeeping) {
        this.boxes = boxes;
        this.bookings = bookings;
        this.inventory = inventory;
        this.ops = ops;
        this.history = history;
        this.pricing = pricing;
        this.housekeeping = housekeeping;
    }

    private int select(Context c, Request r, Quote q, String exclude, boolean immediate) {
        LocalDateTime start = immediate ? c.now() : r.arrival().atTime(15, 0);
        if (start.isBefore(c.now())) start = c.now();
        LocalDateTime end = r.departure().atTime(11, 0).plusMinutes(q.cleaningMinutes());
        return inventory.lockRooms(c.s(), r.product(), start, end, exclude).stream()
                .filter(room -> r.roomNo() == null || room.roomNo() == r.roomNo())
                .filter(Room::available)
                .filter(room -> !immediate || room.ready())
                .map(Room::roomNo)
                .findFirst()
                .orElseThrow(() -> new Problem(409, "NO_ROOM_AVAILABLE"));
    }

    private void assign(
            Context c,
            String no,
            int room,
            LocalDateTime start,
            LocalDateTime due,
            int minutes,
            boolean provisional) {
        inventory.release(c.s(), no);
        inventory.assign(c.s(), no, room, start, due.plusMinutes(minutes));
        history.record(
                c,
                no,
                provisional ? "ROOM_HELD" : "ROOM_ASSIGNED",
                Map.of(),
                Map.of("room", room, "start", start, "due", due),
                "CALENDAR");
    }

    private void settle(Context c, String no, long target, String reason) {
        long paid = bookings.balance(c.s(), no);
        check(target >= 0, "INVALID_BALANCE");
        long difference = target - paid;
        if (difference == 0) return;
        String kind = difference < 0 ? "REFUND" : reason.equals("BOOK") ? "PAYMENT" : "ADDITIONAL";
        bookings.payment(c, no, c.key() + ":" + no + ":" + reason, kind, Math.abs(difference));
        history.record(
                c,
                no,
                kind,
                Map.of("balance", paid),
                Map.of("balance", target, "reason", reason),
                "LEDGER");
    }

    Reservation book(Context c, Request r, boolean walkIn, String recoveredFrom) {
        return book(c, r, walkIn, recoveredFrom, false);
    }

    Reservation book(Context c, Request r, boolean walkIn, String recoveredFrom, boolean early) {
        Quote q = pricing.price(r);
        LocalDate today = c.now().toLocalDate();
        require(
                walkIn ? r.arrival().equals(today) : !r.arrival().isBefore(today),
                "INVALID_ARRIVAL");
        Policy policy = found(inventory.policy(r.policy() == null ? "STANDARD" : r.policy()));
        int room = select(c, r, q, "", walkIn);
        String no = "R%06d".formatted(boxes.nextNo(c.s()));
        String name = r.guestName() == null ? "가상고객-" + no : r.guestName();
        bookings.guest(c, no, name);
        bookings.insert(
                c,
                no,
                name,
                r,
                room,
                q,
                history.encode(q),
                policy,
                recoveredFrom,
                !walkIn && r.roomNo() == null);
        Reservation made = bookings.get(c.s(), no);
        history.record(
                c, no, walkIn ? "WALK_IN" : "RESERVED", Map.of(), state(made), "RESERVATIONS");
        assign(
                c,
                no,
                room,
                walkIn ? c.now() : r.arrival().atTime(15, 0),
                made.dueAt(),
                q.cleaningMinutes(),
                made.roomProvisional());
        settle(c, no, q.total(), "BOOK");
        if (walkIn) return enter(c, made, early, true);
        ops.schedule(c.s(), no, "NO_SHOW", made.guaranteeUntil());
        return made;
    }

    Reservation recover(Context c, Reservation old, Request replacement) {
        check(
                old.status() == Status.NO_SHOW && !bookings.recovered(c.s(), old.reservationNo()),
                "NOT_RECOVERABLE");
        Reservation made = book(c, replacement, true, old.reservationNo());
        history.record(
                c,
                old.reservationNo(),
                "RECOVERED",
                state(old),
                Map.of("replacement", made.reservationNo()),
                "RESERVATIONS");
        return made;
    }

    private long retained(Reservation r, LocalDateTime at, boolean noShow) {
        if (!r.refundable()) return r.roomTotal();
        long first = history.latest(r).nights().getFirst().total();
        if (noShow) return first;
        LocalDateTime cutoff = r.arrivalDate().minusDays(1).atTime(r.cutoffHour(), 0);
        return at.isBefore(cutoff) ? 0 : (first * r.penaltyPct() + 50) / 100;
    }

    Effect preview(Context c, Reservation r, Request change) {
        check(r.status() == Status.CONFIRMED, "NOT_CONFIRMED");
        long current = bookings.balance(c.s(), r.reservationNo()) - r.fees();
        if (change == null) {
            long penalty = retained(r, c.now(), false);
            return new Effect(penalty, current - penalty, 0);
        }
        Quote quote = pricing.price(change);
        require(!change.arrival().isBefore(c.now().toLocalDate()), "INVALID_ARRIVAL");
        require(
                change.policy() == null || change.policy().equals(r.policyCode()),
                "POLICY_IMMUTABLE");
        check(r.refundable(), "NON_REFUNDABLE");
        long charge = retained(r, c.now(), false);
        long diff = quote.total() + charge - current;
        return new Effect(charge, Math.max(0, -diff), Math.max(0, diff));
    }

    Reservation cancel(Context c, Reservation r, boolean noShow) {
        return close(c, r, noShow, retained(r, c.now(), noShow));
    }

    // A guest already registered at the desk must never be charged a no-show fee for a hotel delay.
    void hotelDelayCancellation(Context c, Reservation r) {
        check(
                r.actorType() == Actor.VIRTUAL_GUEST
                        && r.arrivedAt() != null
                        && !c.now().isBefore(r.dueAt()),
                "NOT_CONFIRMED");
        close(c, r, false, 0);
    }

    private Reservation close(Context c, Reservation r, boolean noShow, long penalty) {
        check(r.status() == Status.CONFIRMED, "NOT_CONFIRMED");
        String no = r.reservationNo();
        inventory.release(c.s(), no);
        ops.clearUserPlan(c.s(), no);
        ops.unschedule(c.s(), no);
        bookings.close(c.s(), no, noShow ? Status.NO_SHOW : Status.CANCELLED);
        Reservation updated = bookings.get(c.s(), no);
        history.record(
                c,
                no,
                updated.status().name(),
                state(r),
                Map.of("status", updated.status(), "penalty", penalty),
                "RESERVATIONS");
        settle(c, no, penalty + r.fees(), updated.status().name());
        return updated;
    }

    Reservation change(Context c, Reservation r, Request request) {
        Effect effect = preview(c, r, request);
        Quote q = pricing.price(request);
        int room = select(c, request, q, r.reservationNo(), false);
        if (effect.penalty() > 0) {
            history.record(
                    c,
                    r.reservationNo(),
                    "CHANGE_PENALTY",
                    Map.of(),
                    Map.of("penalty", effect.penalty()),
                    "LEDGER");
            bookings.delay(
                    c.s(), r.reservationNo(), r.dueAt(), Math.toIntExact(effect.penalty()), false);
        }
        ops.clearUserPlan(c.s(), r.reservationNo());
        return revise(c, r, request, room, q, request.arrival().atTime(15, 0), "CHANGED");
    }

    private Reservation revise(
            Context c,
            Reservation r,
            Request request,
            int room,
            Quote q,
            LocalDateTime start,
            String operation) {
        String no = r.reservationNo();
        if (request.guestName() != null) bookings.renameGuest(c.s(), no, request.guestName());
        bookings.revise(
                c.s(),
                no,
                request,
                room,
                q,
                history.encode(q),
                r.status() == Status.CONFIRMED && request.roomNo() == null);
        Reservation updated = bookings.get(c.s(), no);
        assign(c, no, room, start, updated.dueAt(), q.cleaningMinutes(), updated.roomProvisional());
        if (r.status() == Status.CONFIRMED)
            ops.schedule(c.s(), no, "NO_SHOW", updated.guaranteeUntil());
        else {
            ops.schedule(c.s(), no, "OVERDUE", updated.dueAt());
            ops.moveExit(c.s(), no, updated.dueAt().plusHours(1));
        }
        settle(c, no, updated.bill(), operation);
        history.record(c, no, operation, state(r), state(updated), "RESERVATIONS");
        return updated;
    }

    void arrive(Context c, Reservation r) {
        check(c.actor() == r.actorType() && r.status() == Status.CONFIRMED, "NOT_CONFIRMED");
        check(
                !c.now().isBefore(r.arrivalDate().atTime(9, 0))
                        && c.now().isBefore(r.guaranteeUntil()),
                "INVALID_CHECK_IN_TIME");
        bookings.arrived(c.s(), r.reservationNo(), c.now());
        ops.unschedule(c.s(), r.reservationNo());
        history.record(
                c,
                r.reservationNo(),
                "ARRIVED",
                state(r),
                Map.of("arrivedAt", c.now()),
                "RESERVATIONS");
    }

    // A wait-list check never assigns a room. Actual admission rechecks under the room locks.
    Optional<Room> entryRoom(Context c, Reservation r, boolean lock) {
        var end = r.dueAt().plusMinutes(r.cleaningMinutes());
        var candidates =
                lock
                        ? inventory.lockRooms(c.s(), r.product(), c.now(), end, r.reservationNo())
                        : inventory.rooms(c.s(), r.product(), c.now(), end, r.reservationNo());
        return candidates.stream()
                .filter(it -> r.roomProvisional() || it.roomNo() == r.roomNo())
                .filter(it -> it.ready() && it.available())
                .min(Comparator.comparing(it -> it.roomNo() != r.roomNo()));
    }

    Reservation enter(Context c, Reservation r, boolean early, boolean walkIn) {
        check(r.status() == Status.CONFIRMED, "NOT_CONFIRMED");
        LocalDateTime now = c.now();
        LocalDateTime standard = r.arrivalDate().atTime(15, 0);
        String no = r.reservationNo();
        check(
                now.isBefore(r.dueAt())
                        && (now.isBefore(r.guaranteeUntil()) || r.arrivedAt() != null),
                "EXPIRED");
        if (!walkIn || early) {
            check(
                    early
                            ? !now.isBefore(r.arrivalDate().atTime(9, 0)) && now.isBefore(standard)
                            : !now.isBefore(standard),
                    "INVALID_CHECK_IN_TIME");
        }
        check(bookings.balance(c.s(), no) == r.bill(), "UNPAID");
        Room room = entryRoom(c, r, true).orElseThrow(() -> new Problem(409, "ROOM_NOT_READY"));
        int fee = 0;
        if (early) {
            Rule rule = inventory.rule();
            fee = now.getHour() < 12 ? rule.earlyMorning() : rule.earlyAfternoon();
        }
        if (early || r.roomProvisional()) {
            assign(c, no, room.roomNo(), now, r.dueAt(), r.cleaningMinutes(), false);
        }
        bookings.enter(c.s(), no, now, fee, room.roomNo());
        inventory.state(c.s(), room.roomNo(), "OCCUPIED", "CLEAN");
        ops.unschedule(c.s(), no);
        ops.schedule(c.s(), no, "OVERDUE", r.dueAt());
        settle(c, no, r.bill() + fee, "EARLY");
        Reservation entered = bookings.get(c.s(), no);
        history.record(
                c, no, early ? "EARLY_CHECK_IN" : "CHECK_IN", state(r), state(entered), "ROOMS");
        return entered;
    }

    Reservation checkout(Context c, Reservation r) {
        check(r.status() == Status.CHECKED_IN, "NOT_IN_HOUSE");
        String no = r.reservationNo();
        bookings.exit(c.s(), no, c.now());
        ops.clearUserPlan(c.s(), no);
        ops.unschedule(c.s(), no);
        inventory.release(c.s(), no);
        Reservation done = bookings.get(c.s(), no);
        history.record(c, no, "CHECK_OUT", state(r), state(done), "ROOMS");
        housekeeping.vacate(c, r);
        return done;
    }

    Reservation late(Context c, Reservation r, int hour) {
        check(
                r.status() == Status.CHECKED_IN
                        && r.dueAt().getHour() == 11
                        && c.now().isBefore(r.dueAt()),
                "LATE_NOT_ALLOWED");
        require(hour >= 12 && hour <= 14, "INVALID_HOUR");
        LocalDateTime due = r.dueAt().withHour(hour);
        String no = r.reservationNo();
        check(
                inventory
                        .lockRooms(
                                c.s(),
                                r.product(),
                                c.now(),
                                due.plusMinutes(r.cleaningMinutes()),
                                no)
                        .stream()
                        .anyMatch(room -> room.roomNo() == r.roomNo() && room.available()),
                "LATE_CONFLICT");
        assign(
                c,
                no,
                r.roomNo(),
                inventory.activeStart(c.s(), no),
                due,
                r.cleaningMinutes(),
                false);
        bookings.delay(c.s(), no, due, (hour - 11) * inventory.rule().lateHour(), false);
        ops.schedule(c.s(), no, "OVERDUE", due);
        ops.moveExit(c.s(), no, due.plusHours(1));
        Reservation updated = bookings.get(c.s(), no);
        settle(c, no, updated.bill(), "LATE");
        history.record(c, no, "LATE_CHECK_OUT", state(r), state(updated), "CALENDAR");
        return updated;
    }

    void overdue(Context c, Reservation r) {
        String no = r.reservationNo();
        bookings.delay(c.s(), no, r.dueAt(), inventory.rule().overdueFee(), true);
        ops.unschedule(c.s(), no);
        Reservation delayed = bookings.get(c.s(), no);
        settle(c, no, delayed.bill(), "OVERDUE");
        history.record(c, no, "OVERDUE", state(r), state(delayed), "ROOMS");
        housekeeping.impact(c, r.roomNo(), "READY_DELAYED");
    }

    // Retain already consumed nights and reprice only the affected suffix.
    Reservation moveOrExtend(Context c, Reservation r, Move change, boolean extend) {
        check(r.status() == Status.CHECKED_IN && !r.overdue(), "NOT_ACTIVE_STAY");
        LocalDate originalEnd = r.dueAt().toLocalDate();
        LocalDate end = change.departure() == null ? originalEnd : change.departure();
        require(
                extend ? end.isAfter(originalEnd) : !end.isBefore(originalEnd),
                "INVALID_DEPARTURE");
        LocalDate from = extend ? originalEnd : c.now().toLocalDate();
        Pricing.dates(r.arrivalDate(), end);
        Request request =
                new Request(
                        change.product(),
                        r.arrivalDate(),
                        end,
                        r.guestCount(),
                        change.roomNo(),
                        r.policyCode(),
                        r.specialRequest(),
                        null);
        Quote suffix =
                Pricing.quote(
                        found(inventory.product(request.product())),
                        inventory.rule(),
                        from,
                        end,
                        r.guestCount());
        int room;
        if (extend) {
            room = r.roomNo();
            check(
                    inventory
                            .lockRooms(
                                    c.s(),
                                    r.product(),
                                    c.now(),
                                    end.atTime(11, 0).plusMinutes(suffix.cleaningMinutes()),
                                    r.reservationNo())
                            .stream()
                            .anyMatch(x -> x.roomNo() == room && x.available()),
                    "EXTENSION_CONFLICT");
        } else {
            room = select(c, request, suffix, r.reservationNo(), true);
        }
        List<Night> nights =
                new ArrayList<>(
                        history.latest(r).nights().stream()
                                .filter(n -> n.date().isBefore(from))
                                .toList());
        nights.addAll(suffix.nights());
        Quote q =
                new Quote(
                        nights,
                        Pricing.total(nights),
                        suffix.extraBedApplied(),
                        suffix.cleaningMinutes());
        LocalDateTime start = extend ? inventory.activeStart(c.s(), r.reservationNo()) : c.now();
        Reservation updated = revise(c, r, request, room, q, start, extend ? "EXTENDED" : "MOVED");
        if (!extend) {
            housekeeping.vacate(c, r);
            inventory.state(c.s(), room, "OCCUPIED", "CLEAN");
        }
        return updated;
    }
}
