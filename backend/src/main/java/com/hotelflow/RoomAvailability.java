package com.hotelflow;

import static com.hotelflow.Hotel.*;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/** Presentation of stock holds. The reservation service still owns allocation and locking. */
final class RoomAvailability {
    record Card(@JsonUnwrapped Room room, boolean assigned, boolean immediate) {}

    record Stock(String product, String grade, long vacant, long unassignedHolds, long readyNow) {}

    record Board(List<Card> rooms, List<Stock> products) {}

    record Option(
            @JsonUnwrapped Offer offer,
            long unassignedHolds,
            boolean heldBack,
            boolean walkInHeldBack) {}

    private final List<Room> rooms;
    private final Map<Integer, List<Assignment>> byRoom;

    private RoomAvailability(
            InventoryMapper inventory, Sandbox box, LocalDateTime start, LocalDateTime end) {
        var now = box.virtualNow();
        rooms = inventory.rooms(box.sandboxId(), "", now, now.plusSeconds(1), "");
        byRoom =
                inventory.assignments(box.sandboxId(), start, end).stream()
                        .collect(Collectors.groupingBy(Assignment::roomNo));
    }

    private record Window(Room room, long holds, boolean assigned) {
        boolean ready() {
            return room.ready() && !assigned && holds == 0;
        }

        boolean held() {
            return !assigned && holds > 0 && room.open() && !room.delayed();
        }
    }

    private Window window(Room room, LocalDateTime from, LocalDateTime to) {
        var active =
                byRoom.getOrDefault(room.roomNo(), List.of()).stream()
                        .filter(a -> a.startsAt().isBefore(to) && a.endsAt().isAfter(from))
                        .toList();
        long holds = active.stream().filter(Assignment::roomProvisional).count();
        return new Window(room, holds, active.size() > holds);
    }

    // The calendar is ordered by assignment start. Skip directly to the end of
    // each conflicting stay (which already includes its cleaning buffer).
    static Optional<LocalDate> firstArrival(
            InventoryMapper inventory,
            Sandbox box,
            List<Offer> offers,
            LocalDate from,
            int nights) {
        var now = box.virtualNow();
        var last = now.toLocalDate().plusYears(1);
        var view =
                new RoomAvailability(inventory, box, now, last.plusDays(nights + 1).atStartOfDay());
        var cleaning =
                offers.stream()
                        .collect(
                                Collectors.toMap(
                                        o -> o.product().code(), o -> o.quote().cleaningMinutes()));
        LocalDate best = null;
        for (Room room : view.rooms) {
            Integer minutes = cleaning.get(room.product());
            if (minutes == null || !room.open() || room.delayed()) continue;
            LocalDate day = from;
            for (var assignment : view.byRoom.getOrDefault(room.roomNo(), List.of())) {
                var start = day.atTime(15, 0);
                if (start.isBefore(now)) start = now;
                if (!assignment.endsAt().isAfter(start)) continue;
                var end = day.plusDays(nights).atTime(11, 0).plusMinutes(minutes);
                if (!assignment.startsAt().isBefore(end)) break;
                day = assignment.endsAt().toLocalDate();
                if (assignment.endsAt().isAfter(day.atTime(15, 0))) day = day.plusDays(1);
                if (day.isAfter(last)) break;
            }
            if (!day.isAfter(last) && (best == null || day.isBefore(best))) best = day;
        }
        return Optional.ofNullable(best);
    }

    static Board board(InventoryMapper inventory, Sandbox box) {
        var now = box.virtualNow();
        var checkout = now.toLocalDate().plusDays(1).atTime(11, 0);
        var products = inventory.products();
        var end =
                checkout.plusMinutes(
                        products.stream().mapToInt(Product::cleaningMinutes).max().orElse(0));
        var view = new RoomAvailability(inventory, box, now, end);
        List<Card> cards = new ArrayList<>();
        List<Stock> stocks = new ArrayList<>();
        for (var p : products) {
            var windows =
                    view.rooms.stream()
                            .filter(r -> r.product().equals(p.code()))
                            .map(
                                    r ->
                                            view.window(
                                                    r,
                                                    now,
                                                    checkout.plusMinutes(p.cleaningMinutes())))
                            .toList();
            stocks.add(
                    new Stock(
                            p.code(),
                            p.grade(),
                            windows.stream().filter(w -> w.room().vacant()).count(),
                            windows.stream().mapToLong(Window::holds).sum(),
                            windows.stream().filter(Window::ready).count()));
            for (var w : windows) cards.add(new Card(w.room(), w.assigned(), w.ready()));
        }
        cards.sort(Comparator.comparingInt(c -> c.room().roomNo()));
        return new Board(cards, stocks);
    }

    static List<Option> options(
            InventoryMapper inventory,
            Sandbox box,
            LocalDate arrival,
            LocalDate departure,
            List<Offer> offers) {
        if (offers.isEmpty()) return List.of();
        var now = box.virtualNow();
        var start = arrival.atTime(15, 0).isAfter(now) ? arrival.atTime(15, 0) : now;
        var checkout = departure.atTime(11, 0);
        var latest =
                checkout.plusMinutes(
                        offers.stream()
                                .mapToInt(o -> o.quote().cleaningMinutes())
                                .max()
                                .orElseThrow());
        var view =
                new RoomAvailability(
                        inventory, box, arrival.equals(now.toLocalDate()) ? now : start, latest);
        return offers.stream()
                .map(
                        offer -> {
                            var end = checkout.plusMinutes(offer.quote().cleaningMinutes());
                            var rooms =
                                    view.rooms.stream()
                                            .filter(r -> r.product().equals(offer.product().code()))
                                            .toList();
                            var period =
                                    rooms.stream().map(r -> view.window(r, start, end)).toList();
                            return new Option(
                                    offer,
                                    period.stream().mapToLong(Window::holds).sum(),
                                    offer.available() == 0
                                            && offer.vacant() > 0
                                            && period.stream().anyMatch(Window::held),
                                    offer.readyNow() == 0
                                            && arrival.equals(now.toLocalDate())
                                            && rooms.stream()
                                                    .anyMatch(
                                                            r ->
                                                                    r.ready()
                                                                            && view.window(
                                                                                            r, now,
                                                                                            end)
                                                                                    .held()));
                        })
                .toList();
    }
}
