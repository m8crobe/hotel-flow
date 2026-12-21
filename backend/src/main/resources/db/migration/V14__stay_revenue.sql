-- Older synthetic one-night cohorts are replayed from their original seed on startup.
ALTER TABLE hotel.simulation_daily_history
    ADD COLUMN room_revenue bigint CHECK (room_revenue BETWEEN 0 AND payments),
    ADD COLUMN fee_revenue bigint CHECK (fee_revenue >= 0);

-- One row per contracted night, using the last revision only. A move/extension
-- preserves earlier nights. Virtual midnight closes a night, even across DES jumps.
CREATE VIEW hotel.room_night AS
SELECT r.sandbox_id, r.reservation_no, n.date AS stay_day, n.total,
       CASE
         WHEN r.entered_at IS NULL THEN 'BOOKED'
         WHEN r.exited_at IS NOT NULL AND n.date > r.arrival_date
              AND r.exited_at < n.date + time '15:00' THEN 'RETAINED'
         WHEN n.date < b.virtual_now::date OR r.exited_at IS NOT NULL THEN 'EARNED'
         ELSE 'BOOKED'
       END AS recognition,
       r.exited_at::date AS exit_day
FROM hotel.reservation r JOIN hotel.sandbox b USING (sandbox_id)
CROSS JOIN LATERAL jsonb_to_recordset(r.price_snapshot->-1->'nights') n(date date, total bigint)
WHERE r.status IN ('CONFIRMED','CHECKED_IN','COMPLETED');

-- Do not infer income from cash movements. Early departures retain unused
-- charges under the existing settlement policy, without inventing occupied nights.
CREATE VIEW hotel.stay_income AS
SELECT sandbox_id, CASE WHEN recognition='RETAINED' THEN exit_day ELSE stay_day END AS day,
       CASE WHEN recognition='EARNED' THEN total ELSE 0 END AS revenue,
       CASE WHEN recognition='RETAINED' THEN total ELSE 0 END AS fees,
       (recognition='EARNED')::int AS sold
FROM hotel.room_night WHERE recognition <> 'BOOKED'
UNION ALL
SELECT sandbox_id, virtual_at::date, 0::bigint,
       CASE WHEN event_type IN ('CHANGE_PENALTY','CANCELLED','NO_SHOW')
            THEN (after_data->>'penalty')::bigint
            ELSE (after_data->>'amount')::bigint - (before_data->>'amount')::bigint END, 0
FROM hotel.domain_event_log
WHERE result='SUCCESS' AND event_type IN
      ('CHANGE_PENALTY','CANCELLED','NO_SHOW','EARLY_CHECK_IN','LATE_CHECK_OUT','OVERDUE')
UNION ALL
SELECT sandbox_id, day, room_revenue, fee_revenue, occupied
FROM hotel.simulation_daily_history WHERE room_revenue IS NOT NULL;
