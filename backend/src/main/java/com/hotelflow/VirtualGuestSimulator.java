package com.hotelflow;

import static com.hotelflow.GuestDemand.*;
import static com.hotelflow.Hotel.*;
import static com.hotelflow.Problem.*;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
class VirtualGuestSimulator {
    private final SimulationMapper timers;
    private final OperationsMapper queue;
    private final BookingMapper bookings;
    private final InventoryMapper inventory;
    private final Pricing pricing;
    private final BookingService service;
    private final DomainAttempt attempts;
    private final History history;
    private final boolean enabled;

    VirtualGuestSimulator(
            SimulationMapper timers,
            OperationsMapper queue,
            BookingMapper bookings,
            InventoryMapper inventory,
            Pricing pricing,
            BookingService service,
            DomainAttempt attempts,
            History history,
            @Value("${hotel.simulation.guests}") boolean enabled) {
        this.timers = timers;
        this.queue = queue;
        this.bookings = bookings;
        this.inventory = inventory;
        this.pricing = pricing;
        this.service = service;
        this.attempts = attempts;
        this.history = history;
        this.enabled = enabled;
    }

    // Initialize after the historical seed is complete. Resuming a persisted queue never resamples
    // it.
    void initialize(Sandbox box) {
        if (!enabled || timers.start(box.sandboxId()) == 0) return;
        Context c = new Context(box.sandboxId(), box.virtualNow(), Actor.SYSTEM, "initial-plans");
        hour(c, box.seed());
        for (Reservation r : bookings.all(c.s())) {
            if (r.actorType() != Actor.VIRTUAL_GUEST
                    || queue.hasPlan(c.s(), "ARRIVE/" + r.reservationNo())) continue;
            if (r.status() == Status.CHECKED_IN) stay(c, r, box.seed());
            if (r.status() == Status.CONFIRMED) beforeArrival(c, r, box.seed());
        }
    }

    private void hour(Context c, long seed) {
        LocalDateTime hour = c.now().truncatedTo(ChronoUnit.HOURS);
        var rng = random(seed, "hour/" + hour);
        int n = poisson(rng, rate(hour));
        for (int i = 0; i < n; i++) {
            LocalDateTime at = hour.plusSeconds(rng.nextInt(3600)).plusNanos(1000);
            if (at.isAfter(c.now()))
                queue.plan(c.s(), at, 30, "demand/" + hour + "/" + i, "DEMAND", null, null);
        }
        queue.plan(c.s(), hour.plusHours(1), 30, "hour", "HOUR", null, null);
    }

    void process(Context system, Scheduled event, long seed) {
        if (event.kind().equals("HOUR")) {
            hour(system, seed);
            return;
        }
        Context c =
                new Context(
                        system.s(),
                        system.now(),
                        Actor.VIRTUAL_GUEST,
                        "guest/" + event.eventKey() + "/" + system.now());
        if (event.kind().equals("DEMAND")) {
            demand(c, seed, event.eventKey());
            return;
        }
        String no = event.reservationNo();
        Reservation r = bookings.get(c.s(), no);
        if (r == null || r.actorType() != Actor.VIRTUAL_GUEST) return;
        switch (event.kind()) {
            case "ARRIVE" -> {
                if (r.status() != Status.CONFIRMED) return;
                var arrival =
                        attempts.run(
                                c,
                                no,
                                "ARRIVE",
                                () -> {
                                    service.arrive(c, r);
                                    return r;
                                });
                if (arrival.error() == null) plan(c, r, "FRONT", c.now());
            }
            case "ENTER", "RECHECK" -> {
                if (r.status() != Status.CONFIRMED) return;
                if (!c.now().isBefore(r.dueAt())) {
                    service.hotelDelayCancellation(system, r);
                    return;
                }
                if (event.kind().equals("RECHECK")) {
                    if (service.entryRoom(c, r, false).isPresent()) plan(c, r, "FRONT", c.now());
                    else waitForRoom(c, r);
                    return;
                }
                boolean early = c.now().isBefore(r.arrivalDate().atTime(15, 0));
                var admission =
                        attempts.run(c, no, "CHECK_IN", () -> service.enter(c, r, early, false));
                if (admission.error() == null) {
                    if (!queue.hasPlan(c.s(), "EXIT/" + no)) stay(c, admission.value(), seed);
                } else if (admission.error().getMessage().equals("ROOM_NOT_READY")) {
                    waitForRoom(c, r);
                }
            }
            case "CANCEL" -> {
                if (r.status() == Status.CONFIRMED)
                    attempts.run(c, no, "CANCEL", () -> service.cancel(c, r, false));
            }
            case "EXIT" -> {
                if (r.status() == Status.CHECKED_IN)
                    attempts.run(c, no, "CHECK_OUT", () -> service.checkout(c, r));
            }
            case "LATE", "EXTEND" -> {
                if (r.status() != Status.CHECKED_IN) return;
                var change =
                        attempts.run(
                                c,
                                no,
                                event.kind(),
                                () ->
                                        event.kind().equals("LATE")
                                                ? service.late(c, r, 13)
                                                : service.moveOrExtend(
                                                        c,
                                                        r,
                                                        new Move(
                                                                r.product(),
                                                                r.roomNo(),
                                                                r.dueAt()
                                                                        .toLocalDate()
                                                                        .plusDays(1)),
                                                        true));
                if (change.error() == null)
                    plan(c, r, "EXIT", change.value().dueAt().minusMinutes(10));
            }
            default -> throw new IllegalStateException("Unknown simulation event");
        }
    }

    private void demand(Context c, long seed, String key) {
        var rng = random(seed, key);
        var profile = profile(rng, c.now());
        boolean walk = profile == Profile.IMPULSE;
        int people =
                profile.minimum
                        + ((profile == Profile.FAMILY || walk) && rng.nextBoolean() ? 1 : 0);
        LocalDate from = c.now().toLocalDate().plusDays(walk ? 0 : rng.nextInt(1, 15));
        LocalDate to = from.plusDays(profile == Profile.BUSINESS ? 1 : rng.nextInt(1, 4));
        var offers = pricing.search(c.s(), c.now(), from, to, people);
        Offer selected = choose(rng, profile, offers, walk);
        if (selected == null) {
            boolean full =
                    offers.stream().noneMatch(o -> (walk ? o.readyNow() : o.available()) > 0);
            history.append(
                    c,
                    null,
                    "DEMAND_LOST",
                    Map.of(),
                    Map.of("profile", profile, "reason", full ? "SOLD_OUT" : "PRICE"),
                    "REJECTED",
                    "RESERVATIONS");
            return;
        }
        var request =
                new Request(
                        selected.product().code(), from, to, people, null, "STANDARD", null, null);
        var result =
                attempts.run(
                        c,
                        null,
                        walk ? "WALK_IN" : "BOOK",
                        () -> service.book(c, request, walk, null));
        if (result.error() != null) return;
        Reservation r = result.value();
        history.record(
                c,
                r.reservationNo(),
                "GUEST_PROFILE",
                Map.of(),
                Map.of("profile", profile),
                "RESERVATIONS");
        if (walk) stay(c, r, seed);
        else beforeArrival(c, r, seed);
    }

    private void waitForRoom(Context c, Reservation r) {
        var next = c.now().plusMinutes(5);
        plan(c, r, "RECHECK", next.isBefore(r.dueAt()) ? next : r.dueAt());
    }

    private void plan(Context c, Reservation r, String kind, LocalDateTime at) {
        int priority =
                switch (kind) {
                    case "EXIT" -> 10;
                    case "FRONT", "RECHECK" -> 40;
                    default -> 30;
                };
        queue.plan(
                c.s(), at, priority, kind + "/" + r.reservationNo(), kind, r.reservationNo(), null);
    }

    private void beforeArrival(Context c, Reservation r, long seed) {
        var rng = random(seed, "arrival/" + r.reservationNo());
        long lead = ChronoUnit.MINUTES.between(c.now(), r.arrivalDate().atTime(15, 0));
        int draw = rng.nextInt(100);
        if (draw < 10 && lead > 1) {
            plan(c, r, "CANCEL", c.now().plusMinutes(rng.nextLong(1, lead)));
            return;
        }
        if (draw >= 10 && draw < 15)
            return; // No arrival. The common guarantee event settles the booking.
        LocalDateTime at =
                r.arrivalDate()
                        .atStartOfDay()
                        .plusMinutes(
                                draw < 30
                                        ? rng.nextInt(540, 900)
                                        : draw < 85
                                                ? rng.nextInt(900, 1320)
                                                : rng.nextInt(1320, 1680));
        if (!at.isAfter(c.now())) at = c.now().plusMinutes(1);
        if (at.isBefore(r.guaranteeUntil())) plan(c, r, "ARRIVE", at);
    }

    void stay(Context c, Reservation r, long seed) {
        var rng = random(seed, "exit/" + r.reservationNo());
        int draw = rng.nextInt(100);
        LocalDateTime departure =
                r.dueAt()
                        .plusMinutes(
                                draw < 5
                                        ? rng.nextInt(1, 91)
                                        : draw < 20 ? -rng.nextInt(61, 181) : -rng.nextInt(61));
        if (!departure.isAfter(c.now())) departure = c.now().plusMinutes(15);
        plan(c, r, "EXIT", departure);
        LocalDateTime request = r.dueAt().minusHours(3);
        if (request.isAfter(c.now()) && draw >= 20 && draw < 40) {
            plan(c, r, draw < 30 ? "EXTEND" : "LATE", request);
        }
    }

    public record Preset(
            LocalDateTime delayedCheckout,
            LocalDateTime nextArrival,
            List<Integer> rooms,
            List<String> reservationNos) {}

    // Reserve two consecutive stays per room. Neither the occupancy nor the cleaning queue is
    // fabricated.
    Preset preset(Context input) {
        return preset(input, false);
    }

    Preset preset(Context input, boolean keepOneOverdue) {
        List<String> numbers = new ArrayList<>();
        Context c = input.as(Actor.VIRTUAL_GUEST);
        LocalDate day = c.now().toLocalDate().plusDays(1);
        LocalDateTime late = day.plusDays(1).atTime(14, 50);
        int count = queue.housekeepers(c.s()) + (keepOneOverdue ? 2 : 1);
        List<Room> rooms =
                inventory
                        .lockRooms(c.s(), "", day.atTime(15, 0), day.plusDays(2).atTime(12, 0), "")
                        .stream()
                        .filter(Room::available)
                        .limit(count)
                        .toList();
        check(rooms.size() == count, "PRESET_CAPACITY");
        for (Room room : rooms) {
            for (int i = 0; i < 2; i++) {
                LocalDate arrival = day.plusDays(i);
                var request =
                        new Request(
                                room.product(),
                                arrival,
                                arrival.plusDays(1),
                                2,
                                room.roomNo(),
                                "STANDARD",
                                null,
                                null);
                Reservation r = service.book(c, request, false, null);
                plan(c, r, "ARRIVE", arrival.atTime(15, 0));
                numbers.add(r.reservationNo());
                if (i == 0)
                    plan(
                            c,
                            r,
                            "EXIT",
                            keepOneOverdue && room.equals(rooms.getLast())
                                    ? late.plusMinutes(40)
                                    : late);
            }
        }
        var preset =
                new Preset(
                        late,
                        late.plusMinutes(10),
                        rooms.stream().map(Room::roomNo).toList(),
                        numbers);
        history.record(input, null, "CLEANING_BOTTLENECK", Map.of(), preset, "SIMULATION");
        return preset;
    }
}
