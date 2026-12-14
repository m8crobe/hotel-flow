CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE hotel.room_grade (grade text PRIMARY KEY, name text NOT NULL);
CREATE TABLE hotel.room_type (room_type text PRIMARY KEY, name text NOT NULL);
CREATE TABLE hotel.product (
    code text PRIMARY KEY,
    grade text NOT NULL REFERENCES hotel.room_grade,
    room_type text NOT NULL REFERENCES hotel.room_type,
    name text NOT NULL,
    standard_occupancy int NOT NULL CHECK (standard_occupancy > 0),
    max_occupancy int NOT NULL CHECK (max_occupancy >= standard_occupancy),
    base_price int NOT NULL CHECK (base_price > 0),
    extra_bed_fee int NOT NULL CHECK (extra_bed_fee >= 0),
    cleaning_minutes int NOT NULL CHECK (cleaning_minutes > 0),
    extra_cleaning_minutes int NOT NULL CHECK (extra_cleaning_minutes >= 0),
    UNIQUE (grade, room_type)
);
CREATE TABLE hotel.room (
    room_no int PRIMARY KEY, product text NOT NULL REFERENCES hotel.product,
    UNIQUE (product, room_no)
);
CREATE TABLE hotel.pricing_rule (
    version int PRIMARY KEY, weekend_pct int NOT NULL, peak_pct int NOT NULL, off_pct int NOT NULL,
    early_morning int NOT NULL, early_afternoon int NOT NULL, late_hour int NOT NULL, overdue_fee int NOT NULL
);
CREATE TABLE hotel.cancellation_policy (
    code text PRIMARY KEY, cutoff_hour int NOT NULL CHECK (cutoff_hour BETWEEN 0 AND 23),
    penalty_pct int NOT NULL CHECK (penalty_pct BETWEEN 0 AND 100), refundable boolean NOT NULL
);
CREATE TABLE hotel.hotel_policy_doc (
    code text PRIMARY KEY, version int NOT NULL, title text NOT NULL, body text NOT NULL
);

INSERT INTO hotel.room_grade VALUES
 ('STD','스탠다드'), ('DLX','디럭스'), ('FAM','패밀리'), ('STE','스위트'), ('PRE','프레지덴셜');
INSERT INTO hotel.room_type VALUES ('D','더블'), ('T','트윈'), ('F','패밀리 트윈'), ('K','킹');
INSERT INTO hotel.product VALUES
 ('STD-D','STD','D','스탠다드 더블',2,2,100000,0,25,5),
 ('STD-T','STD','T','스탠다드 트윈',2,2,110000,0,25,5),
 ('DLX-D','DLX','D','디럭스 더블',2,3,150000,30000,30,5),
 ('DLX-T','DLX','T','디럭스 트윈',2,3,160000,30000,30,5),
 ('DLX-F','FAM','F','패밀리룸',3,4,190000,30000,35,5),
 ('STE-K','STE','K','스위트',2,3,260000,40000,45,5),
 ('STE-F','PRE','F','프레지덴셜 스위트',3,4,320000,40000,50,5);
INSERT INTO hotel.room
SELECT floor_number * 100 + n, code
FROM (VALUES (1,'STD-D'),(2,'STD-T'),(3,'DLX-D'),(4,'DLX-T'),(5,'DLX-F'),(6,'STE-K'),(7,'STE-F')) f(floor_number,code)
CROSS JOIN LATERAL generate_series(1, CASE WHEN floor_number=7 THEN 1 ELSE 4 END) n;
INSERT INTO hotel.pricing_rule VALUES (1,20,130,90,30000,15000,10000,30000);
INSERT INTO hotel.cancellation_policy VALUES ('STANDARD',18,50,true), ('NON_REFUNDABLE',18,100,false);
INSERT INTO hotel.hotel_policy_doc VALUES
 ('CHECK_IN',1,'입퇴실','입실 15시, 퇴실 11시. 첫 숙박일 다음 날 11시 미도착 시 노쇼 확정.'),
 ('CANCEL',1,'일반 취소','입실일 전날 18시부터 첫 박의 50% 공제. 노쇼는 첫 박 공제.');

CREATE TABLE hotel.sandbox (
    sandbox_id text PRIMARY KEY,
    token_hash text NOT NULL UNIQUE,
    hotel_name varchar(40) NOT NULL CHECK (length(trim(hotel_name))>0),
    virtual_now timestamp NOT NULL,
    seed bigint NOT NULL,
    sim_state text NOT NULL DEFAULT 'MANUAL',
    sim_speed int NOT NULL DEFAULT 0,
    last_active_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    next_reservation bigint NOT NULL DEFAULT 0,
    next_event bigint NOT NULL DEFAULT 0
);
CREATE INDEX sandbox_expiry ON hotel.sandbox(expires_at);
CREATE TABLE hotel.guest (
    sandbox_id text REFERENCES hotel.sandbox ON DELETE CASCADE,
    guest_id text, actor_type text NOT NULL CHECK(actor_type IN ('USER','VIRTUAL_GUEST')),
    guest_name text NOT NULL,
    PRIMARY KEY(sandbox_id,guest_id),
    UNIQUE(sandbox_id,guest_id,actor_type)
);
CREATE TABLE hotel.room_runtime_state (
    sandbox_id text REFERENCES hotel.sandbox ON DELETE CASCADE,
    room_no int REFERENCES hotel.room,
    occupancy_status text NOT NULL DEFAULT 'VACANT' CHECK(occupancy_status IN ('VACANT','OCCUPIED')),
    cleaning_status text NOT NULL DEFAULT 'CLEAN' CHECK(cleaning_status IN ('CLEAN','DIRTY','CLEANING')),
    facility_status text NOT NULL DEFAULT 'NORMAL' CHECK(facility_status IN ('NORMAL','OUT_OF_ORDER')),
    sale_status text NOT NULL DEFAULT 'OPEN' CHECK(sale_status IN ('OPEN','STOPPED')),
    PRIMARY KEY(sandbox_id,room_no),
    CHECK(occupancy_status='VACANT' OR cleaning_status='CLEAN'),
    CHECK(facility_status='NORMAL' OR sale_status='STOPPED')
);
CREATE TABLE hotel.reservation (
    sandbox_id text NOT NULL, reservation_no text NOT NULL,
    guest_id text NOT NULL, actor_type text NOT NULL,
    guest_name text NOT NULL, special_request varchar(500),
    product text NOT NULL, room_no int NOT NULL,
    guest_count int NOT NULL CHECK(guest_count>0),
    extra_bed_applied boolean NOT NULL,
    cleaning_minutes int NOT NULL CHECK(cleaning_minutes>0),
    arrival_date date NOT NULL, due_at timestamp NOT NULL,
    guarantee_until timestamp NOT NULL,
    entered_at timestamp, exited_at timestamp,
    status text NOT NULL CHECK(status IN ('CONFIRMED','CHECKED_IN','COMPLETED','CANCELLED','NO_SHOW')),
    room_total bigint NOT NULL CHECK(room_total>0),
    fees bigint NOT NULL DEFAULT 0 CHECK(fees>=0),
    price_snapshot jsonb NOT NULL,
    policy_code text NOT NULL REFERENCES hotel.cancellation_policy,
    cutoff_hour int NOT NULL, penalty_pct int NOT NULL, refundable boolean NOT NULL,
    overdue boolean NOT NULL DEFAULT false, ready_delayed boolean NOT NULL DEFAULT false,
    arrived_at timestamp, recovered_from text,
    PRIMARY KEY(sandbox_id,reservation_no),
    FOREIGN KEY(sandbox_id,guest_id,actor_type) REFERENCES hotel.guest(sandbox_id,guest_id,actor_type) ON DELETE CASCADE,
    FOREIGN KEY(sandbox_id,room_no) REFERENCES hotel.room_runtime_state ON DELETE CASCADE,
    FOREIGN KEY(product,room_no) REFERENCES hotel.room(product,room_no),
    FOREIGN KEY(sandbox_id,recovered_from) REFERENCES hotel.reservation,
    UNIQUE(sandbox_id,recovered_from),
    CHECK(due_at::date > arrival_date),
    CHECK(guarantee_until=arrival_date + interval '1 day 11 hours')
);
CREATE UNIQUE INDEX one_occupant ON hotel.reservation(sandbox_id,room_no) WHERE status='CHECKED_IN';
CREATE INDEX reservation_status ON hotel.reservation(sandbox_id,status,due_at);
CREATE TABLE hotel.room_assignment (
    sandbox_id text NOT NULL, assignment_id bigint GENERATED ALWAYS AS IDENTITY,
    reservation_no text NOT NULL, room_no int NOT NULL,
    starts_at timestamp NOT NULL, ends_at timestamp NOT NULL,
    active boolean NOT NULL DEFAULT true,
    PRIMARY KEY(sandbox_id,assignment_id),
    FOREIGN KEY(sandbox_id,reservation_no) REFERENCES hotel.reservation ON DELETE CASCADE,
    FOREIGN KEY(sandbox_id,room_no) REFERENCES hotel.room_runtime_state ON DELETE CASCADE,
    CHECK(ends_at>starts_at),
    EXCLUDE USING gist (sandbox_id WITH =, room_no WITH =, tsrange(starts_at,ends_at,'[)') WITH &&) WHERE(active)
);
CREATE UNIQUE INDEX one_assignment ON hotel.room_assignment(sandbox_id,reservation_no) WHERE active;
CREATE TABLE hotel.payment_transaction (
    sandbox_id text NOT NULL, transaction_id bigint GENERATED ALWAYS AS IDENTITY,
    reservation_no text NOT NULL, payment_key text NOT NULL,
    kind text NOT NULL CHECK(kind IN ('PAYMENT','ADDITIONAL','REFUND')),
    amount bigint NOT NULL CHECK(amount>0), paid_at timestamp NOT NULL,
    PRIMARY KEY(sandbox_id,transaction_id), UNIQUE(sandbox_id,payment_key),
    FOREIGN KEY(sandbox_id,reservation_no) REFERENCES hotel.reservation ON DELETE CASCADE
);
CREATE INDEX payments_by_booking ON hotel.payment_transaction(sandbox_id,reservation_no);
CREATE TABLE hotel.virtual_staff (
    sandbox_id text REFERENCES hotel.sandbox ON DELETE CASCADE,
    staff_id int, role text NOT NULL CHECK(role IN ('FRONT','HOUSEKEEPING')),
    status text NOT NULL DEFAULT 'IDLE' CHECK(status IN ('IDLE','BUSY')),
    PRIMARY KEY(sandbox_id,staff_id)
);
CREATE TABLE hotel.cleaning_task (
    sandbox_id text NOT NULL, task_id bigint GENERATED ALWAYS AS IDENTITY,
    reservation_no text NOT NULL, room_no int NOT NULL, staff_id int,
    status text NOT NULL CHECK(status IN ('WAITING','IN_PROGRESS','DONE')),
    priority int NOT NULL, minutes int NOT NULL,
    queued_at timestamp NOT NULL, expected_start timestamp NOT NULL, expected_end timestamp NOT NULL,
    PRIMARY KEY(sandbox_id,task_id),
    FOREIGN KEY(sandbox_id,reservation_no) REFERENCES hotel.reservation ON DELETE CASCADE,
    FOREIGN KEY(sandbox_id,room_no) REFERENCES hotel.room_runtime_state ON DELETE CASCADE,
    FOREIGN KEY(sandbox_id,staff_id) REFERENCES hotel.virtual_staff
);
CREATE UNIQUE INDEX one_task_per_room ON hotel.cleaning_task(sandbox_id,room_no) WHERE status<>'DONE';
CREATE UNIQUE INDEX one_task_per_worker ON hotel.cleaning_task(sandbox_id,staff_id) WHERE status='IN_PROGRESS';
CREATE INDEX cleaning_queue ON hotel.cleaning_task(sandbox_id,status,priority,queued_at);
CREATE TABLE hotel.scheduled_event (
    sandbox_id text NOT NULL, reservation_no text NOT NULL,
    kind text CHECK(kind IN ('NO_SHOW','OVERDUE')), due_at timestamp NOT NULL,
    PRIMARY KEY(sandbox_id,reservation_no,kind),
    FOREIGN KEY(sandbox_id,reservation_no) REFERENCES hotel.reservation ON DELETE CASCADE
);
CREATE INDEX pending_events ON hotel.scheduled_event(sandbox_id,due_at);
CREATE TABLE hotel.domain_event_log (
    sandbox_id text REFERENCES hotel.sandbox ON DELETE CASCADE, seq bigint,
    reservation_no text, virtual_at timestamp NOT NULL, recorded_at timestamptz NOT NULL DEFAULT now(),
    actor_type text NOT NULL CHECK(actor_type IN ('USER','VIRTUAL_GUEST','VIRTUAL_STAFF','SYSTEM')),
    event_type text NOT NULL, before_data jsonb NOT NULL, after_data jsonb NOT NULL,
    result text NOT NULL, screen_key text NOT NULL, correlation_id text NOT NULL,
    PRIMARY KEY(sandbox_id,seq),
    FOREIGN KEY(sandbox_id,reservation_no) REFERENCES hotel.reservation ON DELETE CASCADE
);
CREATE TABLE hotel.process_trace (
    sandbox_id text NOT NULL, reservation_no text NOT NULL, seq bigint NOT NULL,
    PRIMARY KEY(sandbox_id,reservation_no,seq),
    FOREIGN KEY(sandbox_id,reservation_no) REFERENCES hotel.reservation ON DELETE CASCADE,
    FOREIGN KEY(sandbox_id,seq) REFERENCES hotel.domain_event_log ON DELETE CASCADE
);
CREATE TABLE hotel.command_receipt (
    sandbox_id text REFERENCES hotel.sandbox ON DELETE CASCADE, request_key varchar(100),
    fingerprint text NOT NULL, response jsonb NOT NULL,
    PRIMARY KEY(sandbox_id,request_key)
);
