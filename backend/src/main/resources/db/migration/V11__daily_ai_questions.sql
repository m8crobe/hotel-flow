-- Separate local replies at admission so concurrent requests cannot spend the same quota slot.
ALTER TABLE hotel.ai_request ADD COLUMN local_only boolean NOT NULL DEFAULT false;
CREATE INDEX ai_local_burst ON hotel.ai_request(ip_hash, created_at) WHERE local_only;
CREATE INDEX ai_daily_questions ON hotel.ai_request(sandbox_id, created_at) WHERE NOT local_only;
