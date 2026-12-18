ALTER TABLE hotel.ai_preference ADD COLUMN paid_model text;
UPDATE hotel.ai_preference SET paid_model = model WHERE mode <> 'FREE_ONLY';
