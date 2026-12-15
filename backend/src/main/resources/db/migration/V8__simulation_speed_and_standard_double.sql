-- UI multipliers. The old values were real-time ratios, including a different meaning of 1.
ALTER TABLE hotel.sandbox DROP CONSTRAINT sandbox_sim_speed_check;
ALTER TABLE hotel.sandbox ALTER COLUMN sim_speed DROP DEFAULT;
ALTER TABLE hotel.sandbox ALTER COLUMN sim_speed TYPE double precision USING 1.0::double precision;
ALTER TABLE hotel.sandbox ALTER COLUMN sim_speed SET DEFAULT 1,
    ADD CONSTRAINT sandbox_sim_speed_check CHECK (sim_speed IN (0.5,1,2,3));
UPDATE hotel.sandbox SET tick_at=clock_timestamp() WHERE tick_at IS NOT NULL;

UPDATE hotel.product SET max_occupancy=3, extra_bed_fee=30000 WHERE code='STD-D';
