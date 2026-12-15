-- Existing long notes stay intact. New writes are also validated by the booking service.
CREATE FUNCTION hotel.check_note_length() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF length(NEW.special_request)>200 THEN
        RAISE EXCEPTION 'MEMO_TOO_LONG' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER reservation_note_length BEFORE INSERT OR UPDATE OF special_request
    ON hotel.reservation FOR EACH ROW EXECUTE FUNCTION hotel.check_note_length();

CREATE TABLE hotel.ai_preference (
    sandbox_id text PRIMARY KEY REFERENCES hotel.sandbox ON DELETE CASCADE,
    mode text NOT NULL CHECK (mode IN ('AUTO_PAID_FIRST','FREE_ONLY','FALLBACK_SIMULATION')),
    model text NOT NULL
);

-- A single serialization point, independent of hotel lifecycle and virtual time.
CREATE TABLE hotel.ai_budget_state (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    period text NOT NULL DEFAULT to_char(now() AT TIME ZONE 'UTC','YYYY-MM'),
    spent bigint NOT NULL DEFAULT 0 CHECK (spent>=0),
    reserved bigint NOT NULL DEFAULT 0 CHECK (reserved>=0),
    paid_locked boolean NOT NULL DEFAULT false,
    stopped boolean NOT NULL DEFAULT false,
    paid_until timestamptz,
    free_until timestamptz
);
INSERT INTO hotel.ai_budget_state DEFAULT VALUES;

-- Retain anonymous counters and liabilities after TTL, LRU and reset.
CREATE TABLE hotel.ai_request (
    id text PRIMARY KEY,
    sandbox_id text REFERENCES hotel.sandbox ON DELETE SET NULL,
    request_key text NOT NULL, fingerprint text NOT NULL,
    ip_hash text NOT NULL, created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (sandbox_id,request_key)
);
CREATE INDEX ai_request_day ON hotel.ai_request(created_at,ip_hash);
CREATE TABLE hotel.ai_chat_message (
    seq bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sandbox_id text NOT NULL REFERENCES hotel.sandbox ON DELETE CASCADE,
    request_id text UNIQUE NOT NULL REFERENCES hotel.ai_request,
    question varchar(500) NOT NULL, response jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX ai_chat_thread ON hotel.ai_chat_message(sandbox_id,seq);

CREATE TABLE hotel.ai_usage_log (
    id text PRIMARY KEY, request_id text NOT NULL REFERENCES hotel.ai_request,
    period text NOT NULL, api_type text NOT NULL CHECK (api_type IN ('PAID','FREE','FALLBACK')),
    model_alias text NOT NULL, model_code text NOT NULL,
    input_rate numeric NOT NULL, output_rate numeric NOT NULL, krw_per_usd numeric NOT NULL,
    estimate bigint NOT NULL CHECK (estimate>=0),
    state text NOT NULL CHECK (state IN ('RESERVED','SENDING','SETTLED','UNKNOWN','VOID')),
    input_tokens int, output_tokens int, cost_usd numeric, cost_krw numeric,
    latency_ms bigint, result text,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX ai_usage_request ON hotel.ai_usage_log(request_id);
CREATE INDEX ai_usage_day ON hotel.ai_usage_log(created_at);
CREATE INDEX ai_usage_open ON hotel.ai_usage_log(period,state) WHERE state<>'SETTLED';

CREATE TABLE hotel.ai_switch_history (
    seq bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    request_id text REFERENCES hotel.ai_request, period text NOT NULL,
    route text NOT NULL, reason text NOT NULL,
    spent bigint NOT NULL, reserved bigint NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE TABLE hotel.ai_security_audit_log (
    seq bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    request_id text, reason text NOT NULL, policy_version int NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE TABLE hotel.ops_admin_attempt (
    ip_hash text PRIMARY KEY, failures int NOT NULL DEFAULT 0,
    blocked_until timestamptz, updated_at timestamptz DEFAULT clock_timestamp()
);

-- Deliberately exclude guest data, free-form payloads, and payment details.
CREATE VIEW hotel.ai_trace AS
 SELECT e.sandbox_id,t.reservation_no,e.seq,e.virtual_at,e.actor_type,e.event_type,e.result
 FROM hotel.domain_event_log e
 JOIN hotel.process_trace t ON t.sandbox_id=e.sandbox_id AND t.seq=e.seq;
