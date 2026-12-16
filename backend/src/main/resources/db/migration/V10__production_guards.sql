CREATE TABLE hotel.sandbox_start_limit (
    ip_hash text PRIMARY KEY,
    started_at timestamptz NOT NULL,
    attempts integer NOT NULL
);

ALTER TABLE hotel.ai_budget_state
    ADD COLUMN paid_failures integer NOT NULL DEFAULT 0,
    ADD COLUMN free_failures integer NOT NULL DEFAULT 0;
