package com.hotelflow;

import static com.hotelflow.Hotel.*;
import static com.hotelflow.Problem.*;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
class SimulationEngine {
    private final SimulationMapper timers;
    private final HotelClock clock;
    private final OperationsMapper ops;
    private final SandboxMapper boxes;
    private final TransactionTemplate tx;
    private final History history;
    private final boolean automatic;
    private final VirtualGuestSimulator guests;
    private final Instant boot = Instant.now();
    private final Map<String, Integer> failures = new HashMap<>();

    SimulationEngine(
            SimulationMapper timers,
            VirtualGuestSimulator guests,
            HotelClock clock,
            OperationsMapper ops,
            SandboxMapper boxes,
            TransactionTemplate tx,
            History history,
            @Value("${hotel.simulation.auto}") boolean automatic) {
        this.timers = timers;
        this.guests = guests;
        this.clock = clock;
        this.ops = ops;
        this.boxes = boxes;
        this.tx = tx;
        this.history = history;
        this.automatic = automatic;
    }

    @Scheduled(fixedDelayString = "${hotel.simulation.tick-ms}")
    void tick() {
        if (!automatic) return;
        List<String> active = timers.running();
        failures.keySet().retainAll(active);
        for (String s : active) {
            try {
                tx.executeWithoutResult(
                        status -> {
                            Sandbox box = timers.claim(s);
                            if (box == null) return;
                            if (failures.getOrDefault(s, 0) >= 3) {
                                timers.mode(s, "PAUSED", box.simSpeed());
                                history.record(
                                        new Context(s, box.virtualNow(), Actor.SYSTEM, "tick"),
                                        null,
                                        "SIMULATION_FAULT",
                                        Map.of(),
                                        Map.of("state", "PAUSED"),
                                        "SIMULATION");
                            } else synchronize(box, true);
                        });
                failures.remove(s);
            } catch (RuntimeException ex) {
                failures.merge(s, 1, Integer::sum);
                LoggerFactory.getLogger(getClass())
                        .warn("Simulation tick rolled back ({})", ex.getClass().getSimpleName());
            }
        }
    }

    // Called only under the same sandbox row lock as booking commands.
    Sandbox synchronize(Sandbox box, boolean tick) {
        if (!box.simState().equals("RUNNING")) return box;
        guests.initialize(box);
        if (!automatic) return box;
        String s = box.sandboxId();
        var window = timers.window(s);
        if (window.anchor() == null) return box;
        Instant start = window.anchor().isBefore(boot) ? boot : window.anchor();
        long elapsed = ChronoUnit.MICROS.between(start, window.through());
        if (elapsed <= 0) {
            if (window.expired()) timers.anchor(s, null);
            return box;
        }
        // All four multipliers have an exact integer virtual/real time ratio.
        long ratio = Math.round(1200 * box.simSpeed());
        long micros = Math.min(elapsed, Duration.ofDays(7).toSeconds() * 1000000L / ratio);
        LocalDateTime target = box.virtualNow().plus(micros * ratio, ChronoUnit.MICROS);
        Sandbox result = clock.drain(s, target, tick ? 100 : HotelClock.MAX_EVENTS, tick);
        // Charge only the real time actually consumed by this batch.
        long used =
                ChronoUnit.MICROS.between(box.virtualNow(), result.virtualNow()) / ratio;
        timers.anchor(
                s,
                window.expired() && used == elapsed ? null : start.plus(used, ChronoUnit.MICROS));
        return result;
    }

    Sandbox mode(Context c, String state, Double speed) {
        Sandbox before = found(boxes.get(c.s()));
        if (speed != null) require(Set.of(0.5, 1.0, 2.0, 3.0).contains(speed), "INVALID_SPEED");
        timers.mode(
                c.s(),
                state == null ? before.simState() : state,
                speed == null ? before.simSpeed() : speed);
        return report(c, before);
    }

    Sandbox jump(Context c, Advance advance, LocalTime tomorrow, boolean next) {
        Sandbox before = found(boxes.get(c.s()));
        guests.initialize(before);
        LocalDateTime target;
        if (next) {
            target = ops.next(c.s());
            check(target != null, "NO_EVENT");
        } else if (tomorrow != null) {
            target = c.now().toLocalDate().plusDays(1).atTime(tomorrow);
        } else {
            require((advance.minutes() == null) != (advance.target() == null), "INVALID_INPUT");
            if (advance.minutes() != null) {
                require(advance.minutes() > 0 && advance.minutes() <= 10080, "INVALID_MINUTES");
                target = c.now().plusMinutes(advance.minutes());
            } else {
                target = advance.target().truncatedTo(ChronoUnit.MICROS);
                require(target.isAfter(c.now()), "CLOCK_REWIND");
            }
        }
        clock.until(c.s(), target);
        boxes.anchor(c.s());
        return report(c, before);
    }

    private Sandbox report(Context c, Sandbox before) {
        Sandbox result = boxes.get(c.s());
        history.record(
                new Context(c.s(), result.virtualNow(), Actor.USER, c.key()),
                null,
                "CLOCK_CHANGED",
                state(before),
                state(result),
                "SIMULATION");
        return result;
    }

    private Map<String, Object> state(Sandbox box) {
        return Map.of(
                "virtualNow", box.virtualNow(), "state", box.simState(), "speed", box.simSpeed());
    }
}
