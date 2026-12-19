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
    private final VirtualStaffSimulator staff;
    private final VirtualGuestSimulator guests;
    private final GuestEvents customer;

    HotelClock(
            OperationsMapper ops,
            InventoryMapper rooms,
            SandboxMapper boxes,
            BookingMapper bookings,
            BookingService service,
            History history,
            Housekeeping housekeeping,
            VirtualStaffSimulator staff,
            VirtualGuestSimulator guests,
            GuestEvents customer) {
        this.customer = customer;
        this.guests = guests;
        this.staff = staff;
        this.ops = ops;
        this.rooms = rooms;
        this.boxes = boxes;
        this.bookings = bookings;
        this.service = service;
        this.history = history;
        this.housekeeping = housekeeping;
    }

    static final int MAX_EVENTS = 5000;

    Sandbox advance(Context c, long minutes) {
        require(minutes >= 1 && minutes <= 10080, "INVALID_MINUTES");
        return until(c.s(), c.now().plusMinutes(minutes));
    }

    Sandbox until(String s, LocalDateTime target) {
        return drain(s, target, MAX_EVENTS, false);
    }

    Sandbox drain(String s, LocalDateTime target, int budget, boolean partial) {
        Sandbox box = found(boxes.get(s));
        LocalDateTime cursor = box.virtualNow();
        require(!target.isBefore(cursor), "CLOCK_REWIND");
        require(!target.isAfter(cursor.plusDays(7)), "JUMP_LIMIT");
        int count = 0;
        while (count < budget) {
            Scheduled due = ops.take(s, target);
            if (due == null) break;
            if (due.dueAt().isAfter(cursor)) cursor = due.dueAt();
            // Each handler uses the event context. Persist the clock once per atomic batch.
            Context event =
                    new Context(
                            s,
                            cursor,
                            Actor.SYSTEM,
                            "des/" + due.kind() + "/" + due.reservationNo() + "/" + cursor);
            process(event, due, box.seed());
            count++;
        }
        if (count == budget) {
            LocalDateTime next = ops.next(s);
            if (next != null && !next.isAfter(target)) {
                if (!partial) throw new Problem(409, "EVENT_LIMIT");
                target = cursor;
            }
        }
        boxes.clock(s, target);
        return boxes.get(s);
    }

    private void process(Context event, Scheduled due, long seed) {
        String s = event.s();
        switch (due.kind()) {
            case "NO_SHOW", "OVERDUE" -> {
                Reservation r = bookings.get(s, due.reservationNo());
                if (due.kind().equals("NO_SHOW")
                        && r.status() == Status.CONFIRMED
                        && r.arrivedAt() == null
                        && r.guaranteeUntil().equals(due.dueAt())) {
                    service.cancel(event, r, true);
                } else if (due.kind().equals("OVERDUE")
                        && r.status() == Status.CHECKED_IN
                        && !r.overdue()
                        && r.dueAt().equals(due.dueAt())) {
                    service.overdue(event, r);
                }
            }
            case "CLEAN_DONE", "DISPATCH", "FRONT", "FRONT_DONE" -> staff.process(event, due);
            case "USER_ARRIVAL", "USER_EXIT" -> customer.process(event, due);
            default -> guests.process(event, due, seed);
        }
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
