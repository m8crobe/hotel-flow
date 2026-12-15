package com.hotelflow;

import static com.hotelflow.Hotel.*;
import static com.hotelflow.Problem.check;

import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;

/** Only an explicit customer choice can enqueue a USER action. */
@Service
class GuestEvents {
    enum Option {
        EARLY,
        EXTEND,
        LATE,
        OVERDUE
    }

    private final BookingService service;
    private final OperationsMapper queue;
    private final BookingMapper bookings;
    private final History history;
    private final DomainAttempt attempts;

    GuestEvents(
            BookingService service,
            OperationsMapper queue,
            BookingMapper bookings,
            History history,
            DomainAttempt attempts) {
        this.service = service;
        this.queue = queue;
        this.bookings = bookings;
        this.history = history;
        this.attempts = attempts;
    }

    Reservation book(Context c, Request request, boolean walk, Set<Option> options) {
        boolean early = options.contains(Option.EARLY);
        Reservation r = service.book(c, request, walk, null, early);
        if (options.isEmpty()) return r;
        LocalDateTime arrival = r.arrivalDate().atTime(early ? 9 : 15, 0);
        check(!early || c.now().isBefore(r.arrivalDate().atTime(15, 0)), "INVALID_CHECK_IN_TIME");
        String no = r.reservationNo();
        history.record(
                c,
                no,
                "USER_PLAN",
                Map.of(),
                Map.of(
                        "options",
                        options,
                        "arrival",
                        walk || c.now().isAfter(arrival) ? c.now() : arrival),
                "RESERVATIONS");
        if (walk) return stay(c, r, options);
        if (!arrival.isAfter(c.now())) return stay(c, service.enter(c, r, early, false), options);
        queue.plan(
                c.s(),
                arrival,
                40,
                "user/" + no,
                "USER_ARRIVAL",
                no,
                String.join(",", options.stream().map(Option::name).toList()));
        return r;
    }

    private Set<Option> parse(String argument) {
        var options = EnumSet.noneOf(Option.class);
        if (argument != null)
            for (String name : argument.split(",")) options.add(Option.valueOf(name));
        return options;
    }

    Reservation checkIn(Context c, Reservation r, boolean early) {
        String arg = queue.arrivalOptions(c.s(), r.reservationNo());
        Reservation entered = service.enter(c, r, early, false);
        queue.clearUserPlan(c.s(), r.reservationNo());
        return stay(c, entered, parse(arg));
    }

    private Reservation stay(Context c, Reservation r, Set<Option> options) {
        if (options.contains(Option.EXTEND)) {
            r =
                    service.moveOrExtend(
                            c,
                            r,
                            new Move(r.product(), r.roomNo(), r.dueAt().toLocalDate().plusDays(1)),
                            true);
        }
        if (options.contains(Option.LATE)) r = service.late(c, r, 13);
        if (options.contains(Option.OVERDUE))
            queue.delayedExit(c.s(), r.reservationNo(), r.dueAt());
        return r;
    }

    void process(Context event, Scheduled due) {
        Context c = event.as(Actor.USER);
        String no = due.reservationNo();
        Reservation r = bookings.get(c.s(), no);
        if (r == null || r.actorType() != Actor.USER) return;
        if (due.kind().equals("USER_EXIT")) {
            if (r.status() == Status.CHECKED_IN && r.overdue())
                attempts.run(c, no, due.kind(), () -> service.checkout(c, r));
        } else if (r.status() == Status.CONFIRMED) {
            var options = parse(due.argument());
            var entry =
                    attempts.run(
                            c,
                            no,
                            due.kind(),
                            () -> service.enter(c, r, options.contains(Option.EARLY), false));
            if (entry.error() == null) {
                // An extension conflict must not rewind a successful arrival or stop the clock.
                for (Option option : options) {
                    if (option != Option.EARLY)
                        attempts.run(
                                c,
                                no,
                                "USER_" + option,
                                () -> stay(c, bookings.get(c.s(), no), Set.of(option)));
                }
            }
        }
    }
}
