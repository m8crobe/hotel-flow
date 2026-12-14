package com.hotelflow;

import static com.hotelflow.Hotel.*;
import static com.hotelflow.Problem.*;

import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;

@Service
class HotelClock {
    private final OperationsMapper ops;
    private final InventoryMapper rooms;
    private final SandboxMapper boxes;
    private final BookingMapper bookings;
    private final BookingService service;
    private final History history;
    private final Housekeeping housekeeping;

    HotelClock(
            OperationsMapper ops,
            InventoryMapper rooms,
            SandboxMapper boxes,
            BookingMapper bookings,
            BookingService service,
            History history,
            Housekeeping housekeeping) {
        this.ops = ops;
        this.rooms = rooms;
        this.boxes = boxes;
        this.bookings = bookings;
        this.service = service;
        this.history = history;
        this.housekeeping = housekeeping;
    }

    Sandbox advance(Context c, long minutes) {
        require(minutes >= 1 && minutes <= 525600, "INVALID_MINUTES");
        return until(c.s(), c.now().plusMinutes(minutes), c.key());
    }

    // The caller owns the sandbox row lock. Drain all intermediate deadlines in chronological
    // order.
    Sandbox until(String s, LocalDateTime target, String key) {
        LocalDateTime cursor = boxes.get(s).virtualNow();
        require(!target.isBefore(cursor), "CLOCK_REWIND");
        for (LocalDateTime next = ops.next(s);
                next != null && !next.isAfter(target);
                next = ops.next(s)) {
            if (next.isAfter(cursor)) cursor = next;
            Context event = new Context(s, cursor, Actor.SYSTEM, key);
            boxes.clock(s, cursor);
            housekeeping.process(event);
            for (Scheduled due : ops.due(s, cursor)) {
                Reservation r = bookings.get(s, due.reservationNo());
                if (due.kind().equals("NO_SHOW")
                        && r.status() == Status.CONFIRMED
                        && r.arrivedAt() == null) {
                    service.cancel(event, r, true);
                } else if (due.kind().equals("OVERDUE")
                        && r.status() == Status.CHECKED_IN
                        && !r.overdue()) {
                    service.overdue(event, r);
                } else {
                    ops.unschedule(s, r.reservationNo());
                }
            }
        }
        boxes.clock(s, target);
        return boxes.get(s);
    }

    Room facility(Context c, int room, boolean broken) {
        Room before = findRoom(c, room);
        rooms.facility(
                c.s(), room, broken ? "OUT_OF_ORDER" : "NORMAL", broken ? "STOPPED" : "OPEN");
        Context system = c.as(Actor.SYSTEM);
        history.record(
                system,
                null,
                broken ? "FACILITY_FAILURE" : "FACILITY_RESTORED",
                Map.of("room", room, "facility", before.facilityStatus()),
                Map.of("room", room, "sale", broken ? "STOPPED" : "OPEN"),
                "ROOMS");
        if (broken) {
            for (Reservation affected : bookings.affected(c.s(), room)) {
                history.record(
                        system,
                        affected.reservationNo(),
                        "ALTERNATIVE_ROOM_REVIEW",
                        Map.of("room", room),
                        Map.of("facility", "OUT_OF_ORDER"),
                        "CALENDAR");
            }
            housekeeping.impact(system, room, "READY_DELAYED");
        } else {
            housekeeping.revisit(system, room);
        }
        return findRoom(c, room);
    }

    private Room findRoom(Context c, int room) {
        return rooms.lockRooms(c.s(), "", c.now(), c.now().plusSeconds(1), "").stream()
                .filter(r -> r.roomNo() == room)
                .findFirst()
                .orElseThrow(() -> new Problem(404, "ROOM_NOT_FOUND"));
    }
}
