-- The initial simulation date is not an opening date. Older sessions keep their ledger.
ALTER TABLE hotel.sandbox ADD COLUMN initialized_on date;
UPDATE hotel.sandbox SET initialized_on = virtual_now::date;

-- Closed, synthetic daily totals precede the detailed seed. They have no reservation IDs.
CREATE TABLE hotel.simulation_daily_history (
    sandbox_id text NOT NULL REFERENCES hotel.sandbox ON DELETE CASCADE,
    day date NOT NULL,
    occupied integer NOT NULL CHECK (occupied >= 0),
    payments bigint NOT NULL CHECK (payments >= 0),
    refunds bigint NOT NULL CHECK (refunds BETWEEN 0 AND payments),
    reservations integer NOT NULL CHECK (reservations >= 0),
    cancelled integer NOT NULL CHECK (cancelled >= 0),
    no_shows integer NOT NULL CHECK (no_shows >= 0),
    CHECK (occupied + cancelled <= reservations),
    PRIMARY KEY (sandbox_id, day)
);
CREATE INDEX payment_by_time ON hotel.payment_transaction(sandbox_id, paid_at);
