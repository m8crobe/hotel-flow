-- Only names from the server-side callback registry. Never log provider arguments or results.
ALTER TABLE hotel.ai_security_audit_log
    ADD COLUMN tool_names jsonb NOT NULL DEFAULT '[]'::jsonb
    CHECK (jsonb_typeof(tool_names) = 'array');
CREATE INDEX ai_audit_request ON hotel.ai_security_audit_log(request_id, seq)
    WHERE request_id IS NOT NULL;
