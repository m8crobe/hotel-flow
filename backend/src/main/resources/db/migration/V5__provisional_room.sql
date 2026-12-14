-- Existing confirmed assignments keep their previous semantics.
ALTER TABLE hotel.reservation ADD COLUMN room_provisional boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT provisional_before_arrival CHECK (NOT room_provisional OR status='CONFIRMED');
