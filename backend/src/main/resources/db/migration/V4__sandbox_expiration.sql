-- Existing sessions that already expired must stay expired.
UPDATE hotel.sandbox
SET expires_at = last_active_at + interval '336 hours'
WHERE expires_at > statement_timestamp();

CREATE INDEX sandbox_lru ON hotel.sandbox(last_active_at, sandbox_id);
