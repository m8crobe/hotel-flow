package com.hotelflow;

import static com.hotelflow.Hotel.*;
import static com.hotelflow.Problem.*;

import org.springframework.stereotype.Service;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
class Pricing {
    private final InventoryMapper inventory;

    Pricing(InventoryMapper inventory) {
        this.inventory = inventory;
    }

    static void dates(LocalDate arrival, LocalDate departure) {
        require(
                arrival != null
                        && departure != null
                        && departure.isAfter(arrival)
                        && ChronoUnit.DAYS.between(arrival, departure) <= 365,
                "INVALID_PERIOD");
    }

    static Quote quote(Product p, Rule rule, LocalDate from, LocalDate to, int guests) {
        dates(from, to);
        require(guests > 0 && guests <= p.maxOccupancy(), "CAPACITY_EXCEEDED");
        boolean bed = guests > p.standardOccupancy();
        List<Night> nights =
                from.datesUntil(to)
                        .map(
                                date -> {
                                    int weekend =
                                            switch (date.getDayOfWeek()) {
                                                case FRIDAY, SATURDAY ->
                                                        p.basePrice() * rule.weekendPct() / 100;
                                                default -> 0;
                                            };
                                    int season =
                                            switch (date.getMonthValue()) {
                                                case 7, 8 -> rule.peakPct();
                                                case 1, 2 -> rule.offPct();
                                                default -> 100;
                                            };
                                    int extra = bed ? p.extraBedFee() : 0;
                                    long amount =
                                            ((p.basePrice() + (long) weekend) * season + 50) / 100
                                                    + extra;
                                    return new Night(
                                            date,
                                            p.code(),
                                            p.basePrice(),
                                            weekend,
                                            season,
                                            extra,
                                            rule.version(),
                                            amount);
                                })
                        .toList();
        return new Quote(
                nights,
                total(nights),
                bed,
                p.cleaningMinutes() + (bed ? p.extraCleaningMinutes() : 0));
    }

    static long total(List<Night> nights) {
        return nights.stream().mapToLong(Night::total).sum();
    }

    Quote price(Request r) {
        require(r != null && r.product() != null, "PRODUCT_REQUIRED");
        require(r.specialRequest() == null || r.specialRequest().length() <= 200, "MEMO_TOO_LONG");
        require(r.specialRequest() == null || r.specialRequest().indexOf(0) < 0, "INVALID_INPUT");
        require(
                r.guestName() == null
                        || (r.guestName().length() <= 40
                                && r.guestName().chars().noneMatch(Character::isISOControl)),
                "INVALID_GUEST_NAME");
        return quote(
                found(inventory.product(r.product())),
                inventory.rule(),
                r.arrival(),
                r.departure(),
                r.guestCount());
    }

    List<Integer> readyRooms(Sandbox box, LocalDate departure, Offer offer) {
        var end = departure.atTime(11, 0).plusMinutes(offer.quote().cleaningMinutes());
        return inventory
                .rooms(box.sandboxId(), offer.product().code(), box.virtualNow(), end, "")
                .stream()
                .filter(room -> room.ready() && !room.reserved())
                .map(Room::roomNo)
                .toList();
    }

    List<Offer> search(Sandbox box, LocalDate from, LocalDate to, int guests) {
        return search(box.sandboxId(), box.virtualNow(), from, to, guests);
    }

    List<Offer> search(String s, LocalDateTime now, LocalDate from, LocalDate to, int guests) {
        dates(from, to);
        require(guests > 0 && !from.isBefore(now.toLocalDate()), "INVALID_SEARCH");
        Rule rule = inventory.rule();
        List<Offer> offers = new ArrayList<>();
        for (Product p : inventory.products()) {
            if (guests > p.maxOccupancy()) continue;
            Quote q = quote(p, rule, from, to, guests);
            LocalDateTime start = from.atTime(15, 0);
            if (start.isBefore(now)) start = now;
            LocalDateTime end = to.atTime(11, 0).plusMinutes(q.cleaningMinutes());
            List<Room> rooms = inventory.rooms(s, p.code(), start, end, "");
            long ready =
                    (start.equals(now) ? rooms : inventory.rooms(s, p.code(), now, end, ""))
                            .stream().filter(r -> r.ready() && !r.reserved()).count();
            offers.add(
                    new Offer(
                            p,
                            q,
                            rooms.stream().filter(Room::vacant).count(),
                            ready,
                            rooms.stream().filter(Room::available).count(),
                            rooms.stream().filter(Room::reserved).count(),
                            rooms.stream().filter(r -> !r.open()).count(),
                            rooms.size()));
        }
        return offers;
    }
}
