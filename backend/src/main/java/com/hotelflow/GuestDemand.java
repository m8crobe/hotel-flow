package com.hotelflow;

import static com.hotelflow.Hotel.*;

import java.time.*;
import java.util.*;

/** A seeded hourly Poisson process. Draws never depend on wall time, thread order or SQL IDs. */
final class GuestDemand {
    enum Profile {
        BUSINESS(1, 220000),
        FAMILY(3, 320000),
        COUPLE(2, 240000),
        IMPULSE(1, 160000);
        final int minimum;
        final int budget;

        Profile(int minimum, int budget) {
            this.minimum = minimum;
            this.budget = budget;
        }
    }

    static SplittableRandom random(long seed, String key) {
        long hash = seed;
        for (int i = 0; i < key.length(); i++) hash = (hash ^ key.charAt(i)) * 1099511628211L;
        return new SplittableRandom(hash);
    }

    static boolean weekend(LocalDateTime at) {
        return at.getDayOfWeek() == DayOfWeek.FRIDAY || at.getDayOfWeek() == DayOfWeek.SATURDAY;
    }

    static double rate(LocalDateTime hour) {
        int h = hour.getHour();
        double time = h < 7 ? 0.2 : h < 15 ? 1 : h < 22 ? 1.5 : 0.6;
        double season =
                switch (hour.getMonthValue()) {
                    case 7, 8 -> 1.4;
                    case 1, 2 -> 0.8;
                    default -> 1;
                };
        return 2
                * time
                * (hour.getDayOfWeek() == DayOfWeek.MONDAY ? 0.9 : 1)
                * (weekend(hour) ? 1.3 : 1)
                * season;
    }

    static int poisson(SplittableRandom rng, double rate) {
        double limit = Math.exp(-rate);
        int n = 0;
        for (double p = rng.nextDouble(); p > limit; p *= rng.nextDouble()) n++;
        return n;
    }

    static Profile profile(SplittableRandom rng, LocalDateTime at) {
        int pick = rng.nextInt(10);
        if (pick < 2) return Profile.IMPULSE;
        if (pick < 4) return Profile.FAMILY;
        if (pick < 6 && weekend(at)) return Profile.FAMILY;
        if (pick < 7) return Profile.BUSINESS;
        return Profile.COUPLE;
    }

    static Offer choose(SplittableRandom rng, Profile type, List<Offer> offers, boolean walk) {
        // Weighted reservoir, with 0.2 mass assigned to leaving without buying.
        double total = 0.2;
        Offer chosen = null;
        for (Offer o : offers) {
            long available = walk ? o.readyNow() : o.available();
            if (available == 0) continue;
            Product p = o.product();
            double affinity =
                    switch (type) {
                        case BUSINESS -> p.grade().equals("STD") ? 2 : 1;
                        case FAMILY -> p.standardOccupancy() >= 3 ? 3 : 1;
                        case COUPLE -> p.roomType().equals("D") ? 2 : 1;
                        case IMPULSE -> p.basePrice() <= 150000 ? 2 : 1;
                    };
            double weight =
                    affinity
                            * available
                            / o.totalRooms()
                            * Math.exp(
                                    -o.quote().total()
                                            / (double) type.budget
                                            / o.quote().nights().size());
            total += weight;
            if (rng.nextDouble(total) < weight) chosen = o;
        }
        return chosen;
    }
}
