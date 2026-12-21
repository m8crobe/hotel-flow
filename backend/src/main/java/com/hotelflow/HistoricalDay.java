package com.hotelflow;

import java.time.*;
import java.util.*;

/** Closed one-night cohorts for statistics only. Never inject events into the DES queue. */
record HistoricalDay(
        LocalDate day,
        int occupied,
        long payments,
        long refunds,
        long roomRevenue,
        long feeRevenue,
        int reservations,
        int cancelled,
        int noShows) {
    static List<HistoricalDay> generate(
            Hotel.Sandbox box, InventoryMapper inventory, LocalDate detailFrom) {
        var products = inventory.products();
        var rule = inventory.rule();
        var rooms =
                inventory.rooms(
                        box.sandboxId(), "", box.virtualNow(), box.virtualNow().plusSeconds(1), "");
        var capacity = new HashMap<String, Integer>();
        rooms.forEach(room -> capacity.merge(room.product(), 1, Integer::sum));
        LocalDate first = box.virtualNow().toLocalDate().minusYears(1);
        var rates = new HashMap<String, List<Hotel.Night>>();
        for (var product : products) {
            rates.put(
                    product.code(),
                    Pricing.quote(product, rule, first, detailFrom, product.standardOccupancy())
                            .nights());
        }
        var random = new SplittableRandom(box.seed());
        var days = new ArrayList<HistoricalDay>();
        int dueToday = 0;
        long dueFees = 0;
        for (var day = first; day.isBefore(detailFrom); day = day.plusDays(1)) {
            double demand =
                    switch (day.getMonthValue()) {
                        case 7, 8 -> .78;
                        case 1, 2 -> .49;
                        case 12 -> .70;
                        default -> .61;
                    };
            demand +=
                    switch (day.getDayOfWeek()) {
                        case FRIDAY, SATURDAY -> .14;
                        case SUNDAY -> -.06;
                        default -> 0;
                    };
            int occupied = 0, cancelled = 0, noShows = 0;
            long payments = 0, refunds = 0, roomsEarned = 0, nextFees = 0;
            for (var product : products) {
                long rate = rates.get(product.code()).get(days.size()).total();
                for (int room = 0; room < capacity.getOrDefault(product.code(), 0); room++) {
                    if (random.nextDouble() >= demand) continue;
                    long amount = rate;
                    if (product.maxOccupancy() > product.standardOccupancy()
                            && random.nextDouble() < .12) amount += product.extraBedFee();
                    payments += amount;
                    double outcome = random.nextDouble();
                    if (outcome < .08) {
                        cancelled++;
                        refunds += amount / 2; // Same-day cancellation of a one-night stay.
                    } else if (outcome < .11 && day.plusDays(1).isBefore(detailFrom)) {
                        noShows++; // The first night is retained.
                        nextFees += amount;
                    } else {
                        occupied++;
                        roomsEarned += amount;
                    }
                }
            }
            days.add(
                    new HistoricalDay(
                            day,
                            occupied,
                            payments,
                            refunds,
                            roomsEarned,
                            payments - refunds - roomsEarned - nextFees + dueFees,
                            occupied + cancelled + noShows,
                            cancelled,
                            dueToday));
            dueFees = nextFees;
            dueToday = noShows; // No-shows are confirmed the next day at 11:00.
        }
        return days;
    }
}
