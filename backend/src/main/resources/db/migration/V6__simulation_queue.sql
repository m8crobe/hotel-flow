ALTER TABLE hotel.sandbox
    ALTER COLUMN sim_state SET DEFAULT 'RUNNING',
    ALTER COLUMN sim_speed SET DEFAULT 60,
    ADD COLUMN tick_at timestamptz DEFAULT clock_timestamp(),
    ADD COLUMN simulation_started boolean NOT NULL DEFAULT false;
UPDATE hotel.sandbox SET sim_state='RUNNING',sim_speed=60 WHERE sim_state='MANUAL';
ALTER TABLE hotel.sandbox
    ADD CHECK (sim_state IN ('RUNNING','PAUSED')),
    ADD CHECK (sim_speed IN (1,10,60,360));

CREATE TABLE hotel.simulation_event (
    sandbox_id text REFERENCES hotel.sandbox ON DELETE CASCADE,
    seq bigint GENERATED ALWAYS AS IDENTITY,
    due_at timestamp NOT NULL,
    priority smallint NOT NULL,
    event_key text NOT NULL,
    kind text NOT NULL,
    reservation_no text,
    argument text,
    PRIMARY KEY (sandbox_id,seq),
    UNIQUE(sandbox_id,event_key),
    FOREIGN KEY (sandbox_id,reservation_no) REFERENCES hotel.reservation ON DELETE CASCADE
);
CREATE INDEX simulation_order ON hotel.simulation_event(sandbox_id,due_at,priority,seq);
INSERT INTO hotel.simulation_event(sandbox_id,due_at,priority,event_key,kind,reservation_no)
SELECT sandbox_id,due_at,20,'policy/'||reservation_no,kind,reservation_no
FROM hotel.scheduled_event ORDER BY sandbox_id,due_at,reservation_no;
DROP TABLE hotel.scheduled_event;

INSERT INTO hotel.simulation_event(sandbox_id,due_at,priority,event_key,kind,reservation_no,argument)
SELECT t.sandbox_id,greatest(b.virtual_now,CASE WHEN t.status='WAITING' THEN t.expected_start ELSE t.expected_end END),
       CASE WHEN t.status='WAITING' THEN 40 ELSE 10 END,'task/'||t.task_id,
       CASE WHEN t.status='WAITING' THEN 'DISPATCH' ELSE 'CLEAN_DONE' END,t.reservation_no,t.task_id::text
FROM hotel.cleaning_task t JOIN hotel.sandbox b USING(sandbox_id)
WHERE t.status<>'DONE' ORDER BY t.task_id;
