package com.hotelflow;

import static com.hotelflow.Hotel.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.HexFormat;
import java.util.Map;

@Component
class History {
    private final OperationsMapper ops;
    private final ObjectMapper json;

    History(OperationsMapper ops, ObjectMapper json) {
        this.ops = ops;
        this.json = json;
    }

    static String hash(String value) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    <T> T decode(String value, Class<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    Quote latest(Reservation r) {
        var revisions = r.priceSnapshot();
        return json.convertValue(revisions.get(revisions.size() - 1), Quote.class);
    }

    void record(Context c, String no, String event, Object before, Object after, String screen) {
        append(c, no, event, before, after, "SUCCESS", screen);
    }

    void append(
            Context c,
            String no,
            String event,
            Object before,
            Object after,
            String result,
            String screen) {
        long seq = ops.log(c, no, event, encode(before), encode(after), result, screen);
        if (no != null) ops.step(c.s(), no, seq);
    }

    // Explicit projection keeps guest names, notes and payment details out of event streams.
    static Map<String, Object> state(Reservation r) {
        return Map.of(
                "status",
                r.status(),
                "room",
                r.roomNo(),
                "due",
                r.dueAt(),
                "product",
                r.product(),
                "count",
                r.guestCount(),
                "amount",
                r.bill(),
                "overdue",
                r.overdue(),
                "readyDelayed",
                r.readyDelayed());
    }
}
