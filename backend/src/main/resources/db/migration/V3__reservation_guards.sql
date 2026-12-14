-- Enforce the party size against the current product when a booking is made or repriced.
CREATE FUNCTION hotel.validate_capacity() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    p hotel.product%ROWTYPE;
BEGIN
    SELECT * INTO STRICT p FROM hotel.product WHERE code = NEW.product;
    IF NEW.guest_count > p.max_occupancy OR
       NEW.extra_bed_applied <> (NEW.guest_count > p.standard_occupancy) THEN
        RAISE EXCEPTION 'Reservation capacity mismatch' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END
$$;
CREATE TRIGGER reservation_capacity
    BEFORE INSERT OR UPDATE OF product, guest_count, extra_bed_applied ON hotel.reservation
    FOR EACH ROW EXECUTE FUNCTION hotel.validate_capacity();

ALTER TABLE hotel.reservation ADD CONSTRAINT consistent_stay
    CHECK ((status IN ('CHECKED_IN','COMPLETED')) = (entered_at IS NOT NULL)
       AND (status='COMPLETED') = (exited_at IS NOT NULL)
       AND (exited_at IS NULL OR exited_at >= entered_at));

CREATE UNIQUE INDEX one_initial_charge
    ON hotel.payment_transaction(sandbox_id,reservation_no) WHERE kind='PAYMENT';

ALTER TABLE hotel.domain_event_log ADD UNIQUE(sandbox_id,reservation_no,seq);
ALTER TABLE hotel.process_trace ADD CONSTRAINT trace_matches_event
    FOREIGN KEY(sandbox_id,reservation_no,seq)
    REFERENCES hotel.domain_event_log(sandbox_id,reservation_no,seq) ON DELETE CASCADE;
