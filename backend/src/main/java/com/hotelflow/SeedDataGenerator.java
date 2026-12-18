package com.hotelflow;

import static com.hotelflow.Hotel.*;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.*;
import java.util.*;

@Component
class SeedDataGenerator {
    private final BookingService service;
    private final BookingMapper bookings;
    private final HotelClock clock;
    private final SandboxMapper boxes;
    private final int groups;
    private final InventoryMapper inventory;
    private final History history;

    SeedDataGenerator(
            BookingService service,
            BookingMapper bookings,
            HotelClock clock,
            SandboxMapper boxes,
            InventoryMapper inventory,
            History history,
            @Value("${hotel.seed-groups}") int groups) {
        if (groups < 0 || groups > 3)
            throw new IllegalArgumentException("hotel.seed-groups must be 0..3");
        this.service = service;
        this.bookings = bookings;
        this.clock = clock;
        this.boxes = boxes;
        this.groups = groups;
        this.inventory = inventory;
        this.history = history;
    }

    void generate(Sandbox box) {
        if (groups == 0) return;
        LocalDate day = box.virtualNow().toLocalDate();
        String s = box.sandboxId();
        List<String> products =
                new ArrayList<>(List.of("STD-D", "STD-T", "DLX-D", "DLX-T", "DLX-F", "STE-K"));
        Collections.shuffle(products, new Random(box.seed()));
        var detailFrom = day.minusDays(3);
        boxes.archive(s, history.encode(HistoricalDay.generate(box, inventory, detailFrom)));
        boxes.clock(s, detailFrom.atTime(15, 0));
        List<Reservation> pastStays = new ArrayList<>();
        for (int i = 0; i < groups; i++) {
            Context past = context(s, "past-" + i);
            pastStays.add(stay(past, products.get(0), 1));
            Reservation cancelled = reserve(past, products.get(1), day, 1);
            service.cancel(past, cancelled, false);
        }
        clock.until(s, day.minusDays(2).atTime(10, 0));
        for (Reservation done : pastStays) {
            service.checkout(context(s, "exit-" + done.reservationNo()), done);
        }
        clock.until(s, day.minusDays(1).atTime(15, 0));
        List<String> cleaning = new ArrayList<>();
        for (int i = 0; i < groups; i++) {
            Context yesterday = context(s, "yesterday-" + i);
            stay(yesterday, products.get(1), 3);
            stay(yesterday, products.get(2), 1);
            cleaning.add(stay(yesterday, products.get(3), 2).reservationNo());
            reserve(yesterday, products.get(4), day, 2);
            reserve(yesterday, products.get(5), day.plusDays(2), 2);
        }
        clock.until(s, box.virtualNow().minusMinutes(5));
        for (String no : cleaning) service.checkout(context(s, "clean-" + no), bookings.get(s, no));
        clock.until(s, box.virtualNow());
        clock.facility(context(s, "stopped"), 104, true);
    }

    private Context context(String s, String key) {
        return new Context(s, boxes.get(s).virtualNow(), Actor.VIRTUAL_GUEST, "seed-" + key);
    }

    private Reservation stay(Context c, String product, int nights) {
        Reservation r = reserve(c, product, c.now().toLocalDate(), nights);
        return service.enter(c, r, false, false);
    }

    private Reservation reserve(Context c, String product, LocalDate day, int nights) {
        return service.book(
                c,
                new Request(product, day, day.plusDays(nights), 2, null, "STANDARD", null, null),
                false,
                null);
    }
}
