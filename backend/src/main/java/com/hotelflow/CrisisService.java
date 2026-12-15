package com.hotelflow;

import static com.hotelflow.Hotel.*;
import static com.hotelflow.Problem.check;

import org.springframework.stereotype.Service;

import java.util.*;

@Service
class CrisisService {
    enum Scenario {
        CLEANING,
        FACILITY,
        RUSH
    }

    record Impact(int roomNo, String reservationNo, String action) {}

    record Result(Sandbox sandbox, List<Impact> affected) {}

    private final SandboxMapper boxes;
    private final InventoryMapper inventory;
    private final BookingMapper bookings;
    private final BookingService service;
    private final SimulationEngine engine;
    private final HotelClock clock;
    private final VirtualGuestSimulator guests;
    private final History history;

    CrisisService(
            SandboxMapper boxes,
            InventoryMapper inventory,
            BookingMapper bookings,
            BookingService service,
            SimulationEngine engine,
            HotelClock clock,
            VirtualGuestSimulator guests,
            History history) {
        this.boxes = boxes;
        this.inventory = inventory;
        this.bookings = bookings;
        this.service = service;
        this.engine = engine;
        this.clock = clock;
        this.guests = guests;
        this.history = history;
    }

    Result trigger(Context c, Scenario scenario) {
        var box = boxes.get(c.s());
        guests.initialize(box);
        List<Impact> affected =
                switch (scenario) {
                    case CLEANING -> bottleneck(c);
                    case FACILITY -> failure(c);
                    case RUSH -> rush(c.as(Actor.VIRTUAL_GUEST), box.seed());
                };
        var current = boxes.get(c.s());
        history.record(
                new Context(c.s(), current.virtualNow(), c.actor(), c.key()),
                null,
                "CRISIS_" + scenario,
                Map.of(),
                Map.of(
                        "rooms",
                        affected.stream().map(Impact::roomNo).distinct().toList(),
                        "reservationNos",
                        affected.stream().map(Impact::reservationNo).toList()),
                "SIMULATION");
        return new Result(current, affected);
    }

    private List<Impact> bottleneck(Context c) {
        var preset = guests.preset(c, true);
        engine.jump(c, new Advance(null, preset.nextArrival()), null, false);
        var result = new ArrayList<Impact>();
        for (String no : preset.reservationNos()) {
            Reservation r = bookings.get(c.s(), no);
            String action =
                    switch (r.status()) {
                        case CHECKED_IN -> r.overdue() ? "OVERDUE" : "CHECK_IN";
                        case COMPLETED -> "CLEANING";
                        default -> r.readyDelayed() ? "READY_DELAYED" : r.status().name();
                    };
            result.add(new Impact(r.roomNo(), no, action));
        }
        return result;
    }

    private List<Impact> failure(Context c) {
        var tomorrow = c.now().toLocalDate().plusDays(1);
        List<Room> rooms =
                inventory.lockRooms(
                        c.s(), "", tomorrow.atTime(15, 0), tomorrow.plusDays(1).atTime(12, 0), "");
        var open = new HashSet<Integer>();
        for (Room room : rooms) if (room.open()) open.add(room.roomNo());
        // Prefer an assigned virtual reservation. An empty hotel needs a real reservation to
        // review.
        int number =
                bookings.all(c.s()).stream()
                        .filter(
                                r ->
                                        (r.status() == Status.CONFIRMED
                                                        || r.status() == Status.CHECKED_IN)
                                                && open.contains(r.roomNo()))
                        .min(
                                Comparator.comparing((Reservation r) -> r.actorType() == Actor.USER)
                                        .thenComparing(Reservation::roomProvisional))
                        .map(Reservation::roomNo)
                        .orElseGet(
                                () -> {
                                    Room room =
                                            rooms.stream()
                                                    .filter(Room::available)
                                                    .findFirst()
                                                    .orElseThrow(
                                                            () ->
                                                                    new Problem(
                                                                            409,
                                                                            "NO_ROOM_AVAILABLE"));
                                    service.book(
                                            c.as(Actor.VIRTUAL_GUEST),
                                            new Request(
                                                    room.product(),
                                                    tomorrow,
                                                    tomorrow.plusDays(1),
                                                    2,
                                                    room.roomNo(),
                                                    null,
                                                    null,
                                                    null),
                                            false,
                                            null);
                                    return room.roomNo();
                                });
        clock.facility(c, number, true);
        return bookings.affected(c.s(), number).stream()
                .map(r -> new Impact(number, r.reservationNo(), "ALTERNATIVE_ROOM_REVIEW"))
                .toList();
    }

    private List<Impact> rush(Context c, long seed) {
        var today = c.now().toLocalDate();
        List<Room> rooms =
                inventory
                        .lockRooms(c.s(), "", c.now(), today.plusDays(1).atTime(13, 0), "")
                        .stream()
                        .filter(r -> r.ready() && r.available())
                        .limit(5)
                        .toList();
        check(!rooms.isEmpty(), "NO_ROOM_AVAILABLE");
        var result = new ArrayList<Impact>();
        for (Room room : rooms) {
            boolean walk = c.now().getHour() < 9 || result.size() % 2 == 0;
            var request =
                    new Request(
                            room.product(),
                            today,
                            today.plusDays(1),
                            2,
                            room.roomNo(),
                            null,
                            null,
                            null);
            Reservation r = service.book(c, request, walk, null);
            if (!walk) r = service.enter(c, r, c.now().getHour() < 15, false);
            guests.stay(c, r, seed);
            result.add(new Impact(r.roomNo(), r.reservationNo(), walk ? "WALK_IN" : "CHECK_IN"));
        }
        return result;
    }
}
