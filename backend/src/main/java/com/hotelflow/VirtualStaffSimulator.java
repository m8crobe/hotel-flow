package com.hotelflow;

import static com.hotelflow.Hotel.*;

import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;

/** Desk and housekeeping time is virtual. A busy employee is released by a completion event. */
@Service
class VirtualStaffSimulator {
    private final OperationsMapper queue;
    private final BookingMapper bookings;
    private final History history;
    private final Housekeeping housekeeping;

    VirtualStaffSimulator(
            OperationsMapper queue,
            BookingMapper bookings,
            History history,
            Housekeeping housekeeping) {
        this.queue = queue;
        this.bookings = bookings;
        this.history = history;
        this.housekeeping = housekeeping;
    }

    void process(Context c, Scheduled event) {
        switch (event.kind()) {
            case "CLEAN_DONE" -> housekeeping.finish(c, Long.parseLong(event.argument()));
            case "DISPATCH" -> housekeeping.dispatch(c);
            case "FRONT" -> assign(c, event.reservationNo());
            case "FRONT_DONE" ->
                    finish(c, event.reservationNo(), Integer.parseInt(event.argument()));
            default -> throw new IllegalArgumentException(event.kind());
        }
    }

    private void assign(Context c, String no) {
        Reservation r = bookings.get(c.s(), no);
        if (r.status() != Status.CONFIRMED || r.actorType() != Actor.VIRTUAL_GUEST) return;
        Integer id = queue.availableFront(c.s());
        if (id == null) {
            LocalDateTime at = queue.frontAvailableAt(c.s());
            if (at == null) throw new IllegalStateException("Missing front desk release");
            queue.plan(c.s(), at, 40, "front/" + no, "FRONT", no, null);
            return;
        }
        LocalDateTime end = c.now().plusMinutes(r.readyDelayed() ? 5 : 2);
        queue.staff(c.s(), id, "BUSY");
        queue.plan(c.s(), end, 10, "front-done/" + no, "FRONT_DONE", no, id.toString());
        history.record(
                c.as(Actor.VIRTUAL_STAFF),
                no,
                "FRONT_STARTED",
                Map.of("status", "IDLE"),
                Map.of("staff", id, "status", "BUSY", "until", end),
                "STAFF");
    }

    private void finish(Context c, String no, int id) {
        queue.staff(c.s(), id, "IDLE");
        history.record(
                c.as(Actor.VIRTUAL_STAFF),
                no,
                "FRONT_DONE",
                Map.of("staff", id, "status", "BUSY"),
                Map.of("status", "IDLE"),
                "STAFF");
        queue.plan(c.s(), c.now(), 30, "enter/" + no, "ENTER", no, null);
    }
}
