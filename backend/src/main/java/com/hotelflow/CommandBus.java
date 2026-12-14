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
    private final DomainAttempt attempts;
    private final OperationsMapper ops;
    private final History history;
    private final TransactionTemplate tx;
    private final SimulationEngine engine;

    CommandBus(
            SandboxMapper boxes,
            DomainAttempt attempts,
            OperationsMapper ops,
            History history,
            TransactionTemplate tx,
            SimulationEngine engine) {
        this.boxes = boxes;
        this.attempts = attempts;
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
                            DomainAttempt.Result<T> result =
                                    attempts.run(c, no, operation, () -> command.apply(c));
                            if (result.error() != null) return result.error();
                            ops.remember(s, key, fingerprint, history.encode(result.value()));
                            return result.value();
                        });
        if (outcome instanceof Problem error) throw error;
        return type.cast(outcome);
    }
}
