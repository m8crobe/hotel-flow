-- Testcontainers only. Count actual committed row writes, even updates that preserve row counts.
CREATE TABLE IF NOT EXISTS public.business_writes (relation text, operation text)
@@
CREATE OR REPLACE FUNCTION public.observe_write() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO public.business_writes VALUES (TG_TABLE_NAME, TG_OP);
    RETURN NULL;
END $$
@@
DO $$
DECLARE
    relation text;
BEGIN
    FOREACH relation IN ARRAY ARRAY['guest','reservation','room_assignment','payment_transaction',
        'room_runtime_state','virtual_staff','cleaning_task','simulation_event','process_trace']
    LOOP
        EXECUTE format('CREATE OR REPLACE TRIGGER observe_write
            AFTER INSERT OR UPDATE OR DELETE ON hotel.%I FOR EACH ROW
            EXECUTE FUNCTION public.observe_write()', relation);
    END LOOP;
END $$
@@
TRUNCATE hotel.sandbox,hotel.ai_security_audit_log,hotel.ops_admin_attempt,
         hotel.ai_budget_state,public.business_writes CASCADE
@@
INSERT INTO hotel.ai_budget_state DEFAULT VALUES
@@
