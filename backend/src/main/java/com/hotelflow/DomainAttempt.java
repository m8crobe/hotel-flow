package com.hotelflow;

import static com.hotelflow.Hotel.*;
import static com.hotelflow.Problem.*;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;
import java.util.function.Supplier;

/**
 * Both HTTP and queued actions hold the sandbox lock. Reject only this command on business
 * conflicts.
 */
@Service
class DomainAttempt {
    private final BookingMapper bookings;
    private final OperationsMapper ops;
    private final History history;
    private final TransactionTemplate tx;

    DomainAttempt(
            BookingMapper bookings, OperationsMapper ops, History history, TransactionTemplate tx) {
        this.bookings = bookings;
        this.ops = ops;
        this.history = history;
        this.tx = tx;
    }

    record Result<T>(T value, Problem error) {}

    <T> Result<T> run(Context c, String no, String operation, Supplier<T> action) {
        Reservation existing = no == null ? null : found(bookings.get(c.s(), no));
        if (existing != null && existing.actorType() != c.actor())
            throw new Problem(404, "NOT_FOUND");
        return tx.execute(
                status -> {
                    Object point = status.createSavepoint();
                    try {
                        return new Result<>(action.get(), null);
                    } catch (Problem error) {
                        status.rollbackToSavepoint(point);
                        if (existing != null && error.getMessage().equals("ROOM_NOT_READY")) {
                            bookings.flag(c.s(), no, c.now());
                            ops.unschedule(c.s(), no);
                        }
                        history.append(
                                c,
                                no,
                                operation,
                                existing == null ? Map.of() : History.state(existing),
                                Map.of("reason", error.getMessage()),
                                "REJECTED",
                                "RESERVATIONS");
                        return new Result<>(null, error);
                    } finally {
                        status.releaseSavepoint(point);
                    }
                });
    }
}
