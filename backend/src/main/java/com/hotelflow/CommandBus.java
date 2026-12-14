package com.hotelflow;

import static com.hotelflow.Hotel.*;
import static com.hotelflow.Problem.*;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.function.Function;

@Service
class CommandBus {
    private final SandboxMapper boxes;
    private final BookingMapper bookings;
    private final OperationsMapper ops;
    private final History history;
    private final TransactionTemplate tx;
    private final SimulationEngine engine;

    CommandBus(
            SandboxMapper boxes,
            BookingMapper bookings,
            OperationsMapper ops,
            History history,
            TransactionTemplate tx,
            SimulationEngine engine) {
        this.boxes = boxes;
        this.bookings = bookings;
        this.ops = ops;
        this.history = history;
        this.tx = tx;
        this.engine = engine;
    }

    <T> T execute(
            String s,
            Actor actor,
            String key,
            String operation,
            String no,
            Object input,
            Class<T> type,
            Function<Context, T> command) {
        require(key != null && key.matches("[a-zA-Z0-9._-]{1,100}"), "INVALID_IDEMPOTENCY_KEY");
        String fingerprint =
                History.hash(history.encode(Arrays.asList(actor, operation, no, input)));
        Object outcome =
                tx.execute(
                        status -> {
                            Sandbox box = found(boxes.lock(s));
                            Receipt prior = ops.receipt(s, key);
                            if (prior != null) {
                                check(prior.fingerprint().equals(fingerprint), "KEY_REUSED");
                                return history.decode(prior.response(), type);
                            }
                            if (!operation.startsWith("SIM_JUMP") && !operation.equals("ADVANCE"))
                                box = engine.synchronize(box, false);
                            Context c = new Context(s, box.virtualNow(), actor, key);
                            Reservation existing = no == null ? null : found(bookings.get(s, no));
                            if (existing != null && existing.actorType() != actor)
                                throw new Problem(404, "NOT_FOUND");
                            Object savepoint = status.createSavepoint();
                            try {
                                T result = command.apply(c);
                                ops.remember(s, key, fingerprint, history.encode(result));
                                return result;
                            } catch (Problem error) {
                                status.rollbackToSavepoint(savepoint);
                                if (existing != null
                                        && error.getMessage().equals("ROOM_NOT_READY")) {
                                    bookings.flag(s, no, c.now());
                                    ops.unschedule(s, no);
                                }
                                history.append(
                                        c,
                                        no,
                                        operation,
                                        existing == null ? Map.of() : History.state(existing),
                                        Map.of("reason", error.getMessage()),
                                        "REJECTED",
                                        "RESERVATIONS");
                                return error;
                            }
                        });
        if (outcome instanceof Problem error) throw error;
        return type.cast(outcome);
    }
}
