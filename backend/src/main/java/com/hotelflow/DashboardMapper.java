package com.hotelflow;

import static com.hotelflow.Dashboard.*;
import static com.hotelflow.Hotel.*;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

@Mapper
interface DashboardMapper {
    @Select(
            """
SELECT count(*) FILTER (WHERE status='CONFIRMED' AND arrival_date=#{today}) AS arrivals_today,
       count(*) FILTER (WHERE status='CHECKED_IN' AND due_at::date=#{today}) AS departures_today,
       count(*) FILTER (WHERE entered_at::date=#{today}) AS checked_in_today,
       count(*) FILTER (WHERE exited_at::date=#{today}) AS checked_out_today,
       count(*) FILTER (WHERE status='NO_SHOW') AS no_shows,
       count(*) FILTER (WHERE status='CHECKED_IN' AND overdue) AS overdue,
       (SELECT count(*) FROM hotel.cleaning_task WHERE sandbox_id=#{s} AND status='WAITING') AS waiting,
       (SELECT count(*) FROM hotel.cleaning_task WHERE sandbox_id=#{s} AND status='IN_PROGRESS') AS in_progress,
       (SELECT count(*) FROM hotel.room_runtime_state WHERE sandbox_id=#{s} AND sale_status='STOPPED') AS stopped,
       (SELECT coalesce(avg(extract(epoch FROM expected_start-queued_at)/60),0)::float8
        FROM hotel.cleaning_task WHERE sandbox_id=#{s} AND status<>'WAITING') AS average_cleaning_wait_minutes
FROM hotel.reservation r WHERE sandbox_id=#{s}
""")
    Workload workload(String s, LocalDate today);

    @Select(
            """
            SELECT 'OUT_OF_ORDER' AS code,room_no,NULL::text AS reservation_no
            FROM hotel.room_runtime_state WHERE sandbox_id=#{s} AND facility_status='OUT_OF_ORDER'
            UNION ALL
            SELECT 'OVERDUE',room_no,reservation_no FROM hotel.reservation
            WHERE sandbox_id=#{s} AND status='CHECKED_IN' AND overdue
            UNION ALL
            SELECT CASE WHEN st.facility_status='OUT_OF_ORDER' THEN 'ALTERNATIVE_ROOM_REVIEW'
                        ELSE 'READY_DELAYED' END, r.room_no,r.reservation_no
            FROM hotel.reservation r JOIN hotel.room_runtime_state st
              ON st.sandbox_id=r.sandbox_id AND st.room_no=r.room_no
            WHERE r.sandbox_id=#{s} AND r.status IN ('CONFIRMED','CHECKED_IN')
              AND (r.ready_delayed OR st.facility_status='OUT_OF_ORDER')
            UNION ALL
            SELECT 'CLEANING_DELAYED',t.room_no,t.reservation_no
            FROM hotel.cleaning_task t JOIN hotel.sandbox b ON b.sandbox_id=t.sandbox_id
            WHERE t.sandbox_id=#{s} AND t.status='WAITING' AND t.expected_start<=b.virtual_now
            ORDER BY room_no,code,reservation_no
            """)
    List<Alert> alerts(String s);

    @Select(
            """
            SELECT reservation_no,actor_type,status,product,room_no,room_provisional,guest_count,
                   arrival_date,due_at,entered_at,exited_at,arrived_at,
                   EXISTS (SELECT 1 FROM hotel.domain_event_log e
                           WHERE e.sandbox_id=r.sandbox_id AND e.reservation_no=r.reservation_no
                           AND e.event_type='WALK_IN' AND e.result='SUCCESS') AS walk_in,
                   overdue,ready_delayed
            FROM hotel.reservation r WHERE sandbox_id=#{s}
              AND (CAST(#{actor} AS text) IS NULL OR actor_type=#{actor})
              AND (CAST(#{status} AS text) IS NULL OR status=#{status})
              AND CASE #{view}
                WHEN 'ALL' THEN true
                WHEN 'ARRIVAL' THEN status='CONFIRMED' AND arrival_date=#{day}
                WHEN 'DEPARTURE' THEN status='CHECKED_IN' AND due_at::date=#{day}
                WHEN 'IN_HOUSE' THEN status='CHECKED_IN'
                WHEN 'NO_SHOW' THEN status='NO_SHOW'
                WHEN 'OVERDUE' THEN status='CHECKED_IN' AND overdue
                ELSE false END
            ORDER BY arrival_date,reservation_no LIMIT #{limit} OFFSET #{offset}
            """)
    List<Stay> stays(
            String s, Actor actor, Status status, View view, LocalDate day, int limit, int offset);

    @Select(
            """
SELECT v.staff_id,v.role,v.status,t.room_no,t.task_id,coalesce(t.expected_end,f.due_at,b.virtual_now) AS available_at
FROM hotel.virtual_staff v JOIN hotel.sandbox b ON b.sandbox_id=v.sandbox_id
LEFT JOIN hotel.cleaning_task t ON t.sandbox_id=v.sandbox_id AND t.staff_id=v.staff_id AND t.status='IN_PROGRESS'
LEFT JOIN hotel.simulation_event f ON f.sandbox_id=v.sandbox_id AND f.kind='FRONT_DONE' AND f.argument=v.staff_id::text
WHERE v.sandbox_id=#{s} ORDER BY v.staff_id
""")
    List<Staff> staff(String s);

    record Coverage(LocalDate from, LocalDate detailFrom) {}

    @Select("""
        WITH bounds AS (
            SELECT (SELECT min(day) FROM hotel.simulation_daily_history WHERE sandbox_id=#{s}) archive_from,
                   least(initialized_on, virtual_now::date,
                      (SELECT min(virtual_at)::date FROM hotel.domain_event_log WHERE sandbox_id=#{s}),
                      (SELECT min(paid_at)::date FROM hotel.payment_transaction WHERE sandbox_id=#{s})) detail_from
            FROM hotel.sandbox WHERE sandbox_id=#{s}
        )
        SELECT least(archive_from, detail_from) AS "from", detail_from FROM bounds
        """)
    Coverage coverage(String s);

    // Past occupancy is the state immediately before the next midnight. For the current
    // day all entries and exits up to the virtual clock are reflected in the stay rows.
    @Select(
            """
WITH days AS (
    SELECT d::date AS day,d+interval '1 day' AS boundary
    FROM generate_series(#{from}::timestamp,#{to}::timestamp,interval '1 day') d
), inventory AS (
    SELECT count(*) AS rooms FROM hotel.room_runtime_state WHERE sandbox_id=#{s}
), stays AS (
    SELECT d.day,count(r.reservation_no) AS occupied
    FROM days d LEFT JOIN hotel.reservation r ON r.sandbox_id=#{s}
        AND r.entered_at < d.boundary AND (r.exited_at IS NULL OR r.exited_at >= d.boundary)
    GROUP BY d.day
), sales AS (
    SELECT paid_at::date AS day,
           sum(amount) FILTER (WHERE kind IN ('PAYMENT','ADDITIONAL')) AS payments,
           sum(amount) FILTER (WHERE kind='REFUND') AS refunds
    FROM hotel.payment_transaction WHERE sandbox_id=#{s}
      AND paid_at <= (SELECT virtual_now FROM hotel.sandbox WHERE sandbox_id=#{s})
      AND paid_at>=#{from} AND paid_at<#{to}::date+1 GROUP BY paid_at::date
), earned AS (
    SELECT day, sum(revenue) AS revenue, sum(fees) AS fees, sum(sold) AS sold
    FROM hotel.stay_income WHERE sandbox_id=#{s} AND day BETWEEN #{from} AND #{to}
    GROUP BY day
), activity AS (
    SELECT e.virtual_at::date AS day,
           count(*) FILTER (WHERE e.event_type IN ('RESERVED','WALK_IN')) AS total,
           count(*) FILTER (WHERE e.event_type IN ('RESERVED','WALK_IN') AND r.status='CANCELLED') AS cancelled,
           count(*) FILTER (WHERE e.event_type='NO_SHOW') AS no_shows
    FROM hotel.domain_event_log e JOIN hotel.reservation r
      ON r.sandbox_id=e.sandbox_id AND r.reservation_no=e.reservation_no
    WHERE e.sandbox_id=#{s} AND e.result='SUCCESS' AND e.event_type IN ('RESERVED','WALK_IN','NO_SHOW')
      AND e.virtual_at>=#{from} AND e.virtual_at<#{to}::date+1 GROUP BY e.virtual_at::date
), combined AS (
    SELECT a.day,coalesce(h.occupied,a.occupied) AS occupied,
           coalesce(h.payments,b.payments,0) AS payments,coalesce(h.refunds,b.refunds,0) AS refunds,
           coalesce(h.reservations,c.total,0) AS reservations,
           coalesce(h.cancelled,c.cancelled,0) AS cancelled,coalesce(h.no_shows,c.no_shows,0) AS no_shows,
           coalesce(e.revenue,0) AS revenue, coalesce(e.fees,0) AS fees, coalesce(e.sold,0) AS sold,
           h.day IS NOT NULL AS historical
    FROM stays a LEFT JOIN sales b USING(day) LEFT JOIN activity c USING(day)
    LEFT JOIN earned e USING(day)
    LEFT JOIN hotel.simulation_daily_history h ON h.sandbox_id=#{s} AND h.day=a.day
), periods AS (
    SELECT to_char(a.day,#{pattern}) AS period, min(a.day) AS date, max(a.day) AS end_date,
           avg(a.occupied)::float8 AS occupied,
           coalesce(avg(a.occupied::float8/nullif(i.rooms,0)),0) AS occupancy_rate,
           sum(revenue)::bigint AS revenue, sum(fees)::bigint AS fees, sum(sold)::bigint AS sold,
           sum(i.rooms) AS capacity,
           sum(payments)::bigint AS payments, sum(refunds)::bigint AS refunds,
           sum(reservations)::bigint AS reservations, sum(cancelled)::bigint AS cancelled,
           sum(no_shows)::bigint AS no_shows, count(*) FILTER (WHERE historical)::int AS historical_days
    FROM combined a CROSS JOIN inventory i GROUP BY 1
)
SELECT period,date,end_date,occupied,occupancy_rate,payments,refunds,revenue,
       reservations,cancelled,coalesce(cancelled::float8/nullif(reservations,0),0) AS cancellation_rate,no_shows,historical_days,
       fees AS fee_revenue, payments-refunds AS net_receipts, sold AS sold_nights,
       round(revenue::numeric/nullif(sold,0))::bigint AS adr_krw,
       coalesce(round(revenue::numeric/nullif(capacity,0)),0)::bigint AS rev_par_krw
FROM periods ORDER BY date
""")
    List<PeriodStats> statistics(String s, LocalDate from, LocalDate to, String pattern);

    @Select("""
            SELECT d::date AS day, count(n.total) AS booked_rooms, coalesce(sum(n.total),0)::bigint AS booked_krw
            FROM generate_series(#{from}::timestamp,#{to}::timestamp,interval '1 day') d
            LEFT JOIN hotel.room_night n ON n.sandbox_id=#{s} AND n.stay_day=d::date AND n.recognition='BOOKED'
            GROUP BY d ORDER BY d
            """)
    List<Forecast> forecast(String s, LocalDate from, LocalDate to);

    default List<PeriodStats> daily(String s, LocalDate from, LocalDate to) {
        return statistics(s, from, to, Granularity.DAILY.pattern);
    }


    @Select(
            """
            SELECT a.reservation_no,a.room_no,a.starts_at,a.ends_at,r.status,r.overdue,
                   r.ready_delayed,r.room_provisional
            FROM hotel.room_assignment a JOIN hotel.reservation r USING (sandbox_id,reservation_no)
            WHERE a.sandbox_id=#{s} AND a.active AND a.starts_at<#{to}::date+1
                AND (a.ends_at>#{from} OR r.overdue)
            ORDER BY a.room_no,a.starts_at
            """)
    List<Slot> schedule(String s, LocalDate from, LocalDate to);

    @Select(
            """
            SELECT reservation_no,actor_type,status,product,room_no,room_provisional,guest_count,
                   arrival_date,due_at,entered_at,exited_at,arrived_at,
                   EXISTS (SELECT 1 FROM hotel.domain_event_log e
                           WHERE e.sandbox_id=r.sandbox_id AND e.reservation_no=r.reservation_no
                           AND e.event_type='WALK_IN' AND e.result='SUCCESS') AS walk_in,
                   overdue,ready_delayed
            FROM hotel.reservation r WHERE sandbox_id=#{s} AND reservation_no=#{no}
            """)
    Stay stay(String s, String no);

    @Select(
            """
SELECT task_id,reservation_no,room_no,staff_id,status,priority,minutes,queued_at,expected_start,expected_end
FROM hotel.cleaning_task WHERE sandbox_id=#{s} AND status='DONE'
ORDER BY expected_end DESC,task_id DESC LIMIT 100
""")
    List<Task> completed(String s);

    @Select(
            """
            SELECT reservation_no,'PENALTY' AS kind,(after_data->>'penalty')::bigint AS amount,virtual_at AS paid_at
            FROM hotel.domain_event_log WHERE sandbox_id=#{s} AND result='SUCCESS'
                AND event_type IN ('CANCELLED','NO_SHOW','CHANGE_PENALTY')
                AND (after_data->>'penalty')::bigint>0 ORDER BY seq
            """)
    List<Hotel.Payment> penalties(String s);
}
