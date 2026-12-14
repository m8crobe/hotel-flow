package com.hotelflow;

import static com.hotelflow.History.state;
import static com.hotelflow.Hotel.*;

import org.springframework.stereotype.Service;

import java.util.*;

@Service
class Housekeeping {
    private final InventoryMapper rooms;
    private final BookingMapper bookings;
    private final OperationsMapper ops;
    private final History history;

    Housekeeping(
            InventoryMapper rooms, BookingMapper bookings, OperationsMapper ops, History history) {
        this.rooms = rooms;
        this.bookings = bookings;
        this.ops = ops;
        this.history = history;
    }

    void impact(Context c, int room, String reason) {
        for (Reservation next : bookings.affected(c.s(), room)) {
            if (next.status() != Status.CONFIRMED || next.readyDelayed()) continue;
            bookings.flag(c.s(), next.reservationNo(), null);
            history.record(
                    c.as(Actor.SYSTEM),
                    next.reservationNo(),
                    reason,
                    state(next),
                    Map.of("readyDelayed", true, "reviewRoom", room),
                    "CALENDAR");
        }
    }

    void revisit(Context c, int room) {
        boolean ready =
                rooms.lockRooms(c.s(), "", c.now(), c.now().plusSeconds(1), "").stream()
                        .anyMatch(r -> r.roomNo() == room && r.ready());
        if (!ready) return;
        for (Reservation next : bookings.affected(c.s(), room)) {
            if (!next.readyDelayed()) continue;
            bookings.ready(c.s(), next.reservationNo());
            history.record(
                    c.as(Actor.SYSTEM),
                    next.reservationNo(),
                    "ROOM_READY",
                    state(next),
                    Map.of("readyDelayed", false, "room", room),
                    "CALENDAR");
        }
    }

    void vacate(Context c, Reservation old) {
        rooms.state(c.s(), old.roomNo(), "VACANT", "DIRTY");
        boolean urgent =
                bookings.affected(c.s(), old.roomNo()).stream()
                        .anyMatch(r -> r.arrivalDate().equals(c.now().toLocalDate()));
        long task = ops.enqueue(c, old, urgent ? 1 : 2);
        ops.plan(
                c.s(),
                c.now().plusMinutes(1),
                40,
                "task/" + task,
                "DISPATCH",
                old.reservationNo(),
                null);
        history.record(
                c.as(Actor.SYSTEM),
                old.reservationNo(),
                "CLEANING_QUEUED",
                Map.of("room", old.roomNo(), "occupancy", "OCCUPIED"),
                Map.of("cleaning", "DIRTY", "minutes", old.cleaningMinutes()),
                "CLEANING");
    }

    void finish(Context c, long task) {
        for (Task t : ops.tasks(c.s())) {
            if (t.taskId() != task
                    || !t.status().equals("IN_PROGRESS")
                    || t.expectedEnd().isAfter(c.now())) continue;
            ops.finish(c.s(), t.taskId());
            ops.staff(c.s(), t.staffId(), "IDLE");
            rooms.state(c.s(), t.roomNo(), "VACANT", "CLEAN");
            history.record(
                    c.as(Actor.VIRTUAL_STAFF),
                    t.reservationNo(),
                    "CLEANING_DONE",
                    Map.of("staff", t.staffId(), "room", t.roomNo()),
                    Map.of("cleaning", "CLEAN"),
                    "CLEANING");
            revisit(c, t.roomNo());
            ops.plan(c.s(), c.now(), 40, "release/" + task, "DISPATCH", t.reservationNo(), null);
            return;
        }
    }

    void dispatch(Context c) {
        for (Task t : ops.tasks(c.s())) {
            if (!t.status().equals("WAITING") || t.expectedStart().isAfter(c.now())) continue;
            Integer id = ops.availableStaff(c.s());
            if (id == null) {
                history.record(
                        c,
                        t.reservationNo(),
                        "CLEANING_DELAYED",
                        Map.of(),
                        Map.of("room", t.roomNo()),
                        "CLEANING");
                return;
            }
            ops.staff(c.s(), id, "BUSY");
            ops.start(c.s(), t.taskId(), id, c.now());
            ops.plan(
                    c.s(),
                    c.now().plusMinutes(t.minutes()),
                    10,
                    "done/" + t.taskId(),
                    "CLEAN_DONE",
                    t.reservationNo(),
                    Long.toString(t.taskId()));
            rooms.state(c.s(), t.roomNo(), "VACANT", "CLEANING");
            history.record(
                    c.as(Actor.VIRTUAL_STAFF),
                    t.reservationNo(),
                    "CLEANING_STARTED",
                    Map.of("room", t.roomNo(), "cleaning", "DIRTY"),
                    Map.of("staff", id, "cleaning", "CLEANING"),
                    "CLEANING");
            return;
        }
    }
}
