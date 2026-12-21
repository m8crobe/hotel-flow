package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.*;

import com.fasterxml.jackson.databind.JsonNode;

import org.apache.ibatis.annotations.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
interface AiMapper {
    @Select(
            """
WITH cash AS (
    SELECT CASE WHEN kind='REFUND' THEN 0 ELSE amount END AS paid,
           CASE WHEN kind='REFUND' THEN amount ELSE 0 END AS refunded
    FROM hotel.payment_transaction WHERE sandbox_id=#{s} AND paid_at <= #{now}
    UNION ALL
    SELECT payments, refunds FROM hotel.simulation_daily_history WHERE sandbox_id=#{s} AND day < #{now}::date
), income AS (
    SELECT coalesce(sum(revenue) FILTER (WHERE day=#{now}::date),0) AS today,
           coalesce(sum(revenue) FILTER (WHERE day>=date_trunc('month',#{now}::timestamp)),0) AS month_total,
           coalesce(sum(revenue),0) AS total, coalesce(sum(fees),0) AS fees
    FROM hotel.stay_income WHERE sandbox_id=#{s} AND day <= #{now}::date
)
SELECT today AS today_net_revenue_krw, month_total AS month_net_revenue_krw,
       paid AS total_gross_revenue_krw, refunded AS total_refund_krw, total AS total_net_revenue_krw,
       paid-refunded AS total_net_receipts_krw, fees AS total_fees_krw,
       (SELECT coalesce(sum(total),0) FROM hotel.room_night
         WHERE sandbox_id=#{s} AND stay_day=#{now}::date AND recognition='BOOKED') AS today_booked_krw
FROM income CROSS JOIN (SELECT coalesce(sum(paid),0) AS paid, coalesce(sum(refunded),0) AS refunded FROM cash) c
""")
    AiReadService.Revenue revenue(String s, LocalDateTime now);

    @Select("SELECT mode,model FROM hotel.ai_preference WHERE sandbox_id=#{s}")
    Preference preference(String s);

    @Insert(
            """
            INSERT INTO hotel.ai_preference AS saved(sandbox_id,mode,model,paid_model)
            VALUES(#{s},#{p.mode},#{p.model},CASE WHEN #{p.mode}<>'FREE_ONLY' THEN #{p.model} END)
            ON CONFLICT(sandbox_id) DO UPDATE SET mode=excluded.mode,model=excluded.model,
                paid_model=coalesce(excluded.paid_model,saved.paid_model)
            """)
    void prefer(String s, Preference p);

    @Select("SELECT paid_model FROM hotel.ai_preference WHERE sandbox_id=#{s}")
    String paidModel(String s);

    record Request(String id, String fingerprint, JsonNode response) {}

    @Select(
            """
            SELECT r.id,r.fingerprint,m.response FROM hotel.ai_request r
            LEFT JOIN hotel.ai_chat_message m ON m.sandbox_id=r.sandbox_id AND m.request_id=r.id
            WHERE r.sandbox_id=#{s} AND r.request_key=#{key}
            """)
    Request existing(String s, String key);

    @Insert(
            """
            INSERT INTO hotel.ai_request(id,sandbox_id,request_key,fingerprint,ip_hash,local_only)
            VALUES(#{id},#{s},#{key},#{fingerprint},#{ip},#{local})
            """)
    void start(String id, String s, String key, String fingerprint, String ip, boolean local);

    String TODAY = "date_trunc('day',statement_timestamp(),'UTC')";

    @Select(
            "SELECT count(*) FROM hotel.ai_request WHERE sandbox_id=#{s} AND NOT local_only AND"
                    + " created_at>="
                    + TODAY)
    int sessionCount(String s);

    @Select(
            "SELECT count(*) FROM hotel.ai_request WHERE local_only AND ip_hash=#{ip} "
                    + "AND created_at > statement_timestamp()-interval '1 minute'")
    int localBurst(String ip);

    record Counts(long total, long byIp) {}

    @Select(
            "SELECT count(*) AS total,count(*) FILTER(WHERE ip_hash=#{ip}) AS by_ip FROM"
                    + " hotel.ai_request WHERE NOT local_only AND created_at>="
                    + TODAY)
    Counts requests(String ip);

    @Select(
            """
SELECT count(*) AS total,count(*) FILTER(WHERE r.ip_hash=(SELECT ip_hash FROM hotel.ai_request WHERE id=#{request})) AS by_ip
FROM hotel.ai_usage_log u JOIN hotel.ai_request r ON r.id=u.request_id
WHERE u.api_type<>'FALLBACK' AND u.state<>'VOID' AND u.created_at>=
"""
                    + TODAY)
    Counts calls(String request);

    @Select(
            "SELECT EXISTS(SELECT 1 FROM hotel.ai_request WHERE id=#{request} AND sandbox_id=#{s}"
                    + " AND NOT local_only)")
    boolean active(String s, String request);

    @Insert(
            """
INSERT INTO hotel.ai_chat_message(sandbox_id,request_id,question,response)
SELECT sandbox_id,id,#{q},CAST(#{json} AS jsonb) FROM hotel.ai_request WHERE id=#{request} AND sandbox_id=#{s}
""")
    int save(String s, String request, String q, String json);

    record Turn(String question, JsonNode response, Instant createdAt) {}

    @Select(
            """
            SELECT question,response,created_at FROM (
              SELECT seq,question,response,created_at FROM hotel.ai_chat_message
              WHERE sandbox_id=#{s} ORDER BY seq DESC LIMIT #{limit}
            ) turns ORDER BY seq
            """)
    List<Turn> history(String s, int limit);

    record Stats(
            long calls,
            long success,
            long throttled,
            long fallbacks,
            long inputTokens,
            long outputTokens,
            BigDecimal usd,
            BigDecimal krw,
            long p95Ms) {}

    @Select(
            """
SELECT count(*) FILTER(WHERE api_type<>'FALLBACK' AND state<>'VOID') AS calls,
  count(*) FILTER(WHERE result IN ('OK','TOOL')) AS success,
  count(*) FILTER(WHERE result='HTTP_429') AS throttled,
  count(*) FILTER(WHERE api_type='FALLBACK' AND NOT r.local_only) AS fallbacks,
  coalesce(sum(input_tokens),0) AS input_tokens,coalesce(sum(output_tokens),0) AS output_tokens,
  coalesce(sum(cost_usd),0) AS usd,coalesce(sum(cost_krw),0) AS krw,
  coalesce(percentile_disc(0.95) WITHIN GROUP (ORDER BY latency_ms),0) AS p95_ms
FROM hotel.ai_usage_log u JOIN hotel.ai_request r ON r.id=u.request_id
WHERE r.sandbox_id=#{s} AND u.created_at>=
"""
                    + TODAY)
    Stats stats(String s);

    record Decision(String route, String reason, Instant createdAt) {}

    @Select(
            """
SELECT h.route,h.reason,h.created_at FROM hotel.ai_switch_history h JOIN hotel.ai_request r ON r.id=h.request_id
WHERE r.sandbox_id=#{s} ORDER BY h.seq DESC LIMIT 10
""")
    List<Decision> recent(String s);

    @Insert(
            "INSERT INTO hotel.ai_security_audit_log(request_id,reason)"
                    + " VALUES(#{request},translate(#{code},chr(13)||chr(10),''))")
    void audit(String request, String code);

    @Insert(
            """
            INSERT INTO hotel.ai_security_audit_log(request_id,reason,tool_names)
            VALUES(#{request},translate(#{code},chr(13)||chr(10),''),CAST(#{names} AS jsonb))
            """)
    void auditTools(String request, String code, String names);

    @Select(
            """
            SELECT reservation_no FROM hotel.reservation
            WHERE sandbox_id=#{s} AND (CAST(#{actor} AS text) IS NULL OR actor_type=#{actor})
            ORDER BY length(reservation_no) DESC, reservation_no DESC LIMIT 1
            """)
    String latestReservation(String s, Hotel.Actor actor);

    @Select(
            """
            SELECT reservation_no FROM hotel.reservation
            WHERE sandbox_id=#{s} AND room_no=#{room} AND status='CHECKED_IN'
            """)
    String occupiedReservation(String s, int room);

    record BookingTotals(
            String actorType,
            long total,
            long confirmed,
            long inHouse,
            long inHouseGuests,
            long completed,
            long cancelled,
            long noShows,
            long awaitingRoom) {}

    @Select(
            """
            SELECT actor_type, count(*) AS total,
              count(*) FILTER (WHERE status='CONFIRMED') AS confirmed,
              count(*) FILTER (WHERE status='CHECKED_IN') AS in_house,
              coalesce(sum(guest_count) FILTER (WHERE status='CHECKED_IN'),0) AS in_house_guests,
              count(*) FILTER (WHERE status='COMPLETED') AS completed,
              count(*) FILTER (WHERE status='CANCELLED') AS cancelled,
              count(*) FILTER (WHERE status='NO_SHOW') AS no_shows,
              count(*) FILTER (WHERE status='CONFIRMED' AND room_provisional) AS awaiting_room
            FROM hotel.reservation WHERE sandbox_id=#{s} GROUP BY actor_type ORDER BY actor_type
            """)
    List<BookingTotals> bookingTotals(String s);

    // Keep the lookup key server-side. Both model routes see only the typed itinerary.
    record Itinerary(
            @com.fasterxml.jackson.annotation.JsonIgnore String reservationNo,
            String actorType,
            String status,
            String product,
            String name,
            Integer room,
            int guestCount,
            LocalDateTime bookedAt,
            java.time.LocalDate arrival,
            LocalDateTime dueAt,
            long paidKrw,
            long refundedKrw,
            long matches) {}

    @Select(
            """
SELECT r.reservation_no,r.actor_type,r.status,r.product,p.name,
       CASE WHEN NOT r.room_provisional THEN r.room_no END AS room,r.guest_count,
       pay.booked_at,r.arrival_date AS arrival,r.due_at,
       coalesce(pay.paid,0) AS paid_krw,coalesce(pay.refunded,0) AS refunded_krw,
       count(*) OVER () AS matches
FROM hotel.reservation r JOIN hotel.product p ON p.code=r.product
CROSS JOIN LATERAL (
    SELECT min(paid_at) FILTER (WHERE kind='PAYMENT') AS booked_at,
           sum(amount) FILTER (WHERE kind IN ('PAYMENT','ADDITIONAL')) AS paid,
           sum(amount) FILTER (WHERE kind='REFUND') AS refunded
    FROM hotel.payment_transaction t
    WHERE t.sandbox_id=r.sandbox_id AND t.reservation_no=r.reservation_no
) pay
WHERE r.sandbox_id=#{s} AND (#{no}='' OR r.reservation_no=#{no})
  AND (#{actor}='ALL' OR r.actor_type=#{actor})
  AND (#{product}='ALL' OR r.product=#{product} OR p.name=#{product})
  AND (#{status}='ALL' OR r.status=#{status})
  AND (#{by}='ALL' OR CASE #{by}
         WHEN 'BOOKED' THEN pay.booked_at::date BETWEEN #{start} AND #{end}
         WHEN 'ARRIVAL' THEN r.arrival_date BETWEEN #{start} AND #{end}
         WHEN 'DEPARTURE' THEN r.due_at::date BETWEEN #{start} AND #{end}
         WHEN 'STAY' THEN r.arrival_date<=#{end} AND r.due_at::date>#{start}
       END)
ORDER BY pay.booked_at DESC NULLS LAST,length(r.reservation_no) DESC,r.reservation_no DESC
LIMIT 10
""")
    List<Itinerary> itineraries(
            String s,
            String no,
            String actor,
            String product,
            String status,
            String by,
            java.time.LocalDate start,
            java.time.LocalDate end);

    record Stay(
            String actorType,
            String status,
            String name,
            Integer room,
            boolean provisional,
            int guestCount,
            boolean extraBed,
            java.time.LocalDate arrival,
            LocalDateTime dueAt,
            boolean overdue,
            boolean readyDelayed,
            long roomTotalKrw,
            long feesKrw) {}

    @Select(
            """
SELECT r.actor_type,r.status,p.name,CASE WHEN NOT r.room_provisional THEN r.room_no END AS room,
  r.room_provisional AS provisional,r.guest_count,r.extra_bed_applied AS extra_bed,
  r.arrival_date AS arrival,r.due_at,r.overdue,r.ready_delayed,r.room_total AS room_total_krw,
  r.fees AS fees_krw
FROM hotel.reservation r JOIN hotel.product p ON p.code=r.product
WHERE r.sandbox_id=#{s} AND (#{room}=0 OR (NOT r.room_provisional AND r.room_no=#{room}))
  AND r.status IN ('CONFIRMED','CHECKED_IN') AND r.arrival_date<=#{day}
  AND (r.due_at::date>=#{day} OR (r.overdue AND #{day}=#{today}))
ORDER BY r.arrival_date,r.room_no,r.reservation_no LIMIT 51
""")
    List<Stay> stays(String s, java.time.LocalDate day, java.time.LocalDate today, int room);

    record PaymentSum(String actorType, String kind, long transactions, long amountKrw) {}

    @Select(
            """
SELECT r.actor_type,t.kind,count(*) AS transactions,sum(t.amount) AS amount_krw
FROM hotel.payment_transaction t JOIN hotel.reservation r USING(sandbox_id,reservation_no)
WHERE t.sandbox_id=#{s} AND t.paid_at>=#{day} AND t.paid_at<#{day}::date+1
  AND (#{room}=0 OR (NOT r.room_provisional AND r.room_no=#{room}))
GROUP BY r.actor_type,t.kind ORDER BY r.actor_type,t.kind
""")
    List<PaymentSum> paymentTotals(String s, java.time.LocalDate day, int room);

    @Select(
            """
            SELECT virtual_at,actor_type,event_type,result FROM hotel.domain_event_log
            WHERE sandbox_id=#{s} AND virtual_at>=#{day} AND virtual_at<#{day}::date+1
            ORDER BY seq DESC LIMIT 20
            """)
    List<TraceStep> latestEvents(String s, java.time.LocalDate day);

    record Preparation(int room, String cause, java.time.LocalDateTime expectedEnd) {}

    @Select(
            """
SELECT r.room_no,
  CASE WHEN stay.overdue THEN '무단 퇴실 지연으로 청소 시작 불가'
       WHEN stay.room_no IS NOT NULL THEN '이전 투숙객 점유 중'
       WHEN task.status='WAITING' THEN '청소 대기 중'
       WHEN task.status='IN_PROGRESS' THEN '청소 완료 예정 시각 초과'
       ELSE '청소 미완료' END AS cause, task.expected_end
FROM hotel.reservation r
JOIN hotel.room_runtime_state st USING(sandbox_id,room_no)
LEFT JOIN hotel.cleaning_task task ON task.sandbox_id=r.sandbox_id
  AND task.room_no=r.room_no AND task.status<>'DONE'
LEFT JOIN hotel.reservation stay ON stay.sandbox_id=r.sandbox_id
  AND stay.room_no=r.room_no AND stay.status='CHECKED_IN'
WHERE r.sandbox_id=#{s} AND r.arrival_date=#{day} AND r.status='CONFIRMED'
  AND (stay.overdue OR (stay.room_no IS NOT NULL AND
         greatest(#{now},stay.due_at)+stay.cleaning_minutes*interval '1 minute'>#{deadline})
    OR (st.cleaning_status<>'CLEAN' AND (task.task_id IS NULL OR task.expected_end>#{deadline}
      OR (task.status='WAITING' AND #{now}+task.minutes*interval '1 minute'>#{deadline}))))
ORDER BY r.room_no
""")
    List<Preparation> preparation(
            String s,
            java.time.LocalDate day,
            java.time.LocalDateTime now,
            java.time.LocalDateTime deadline);

    @Select(
            """
            SELECT stay.room_no,stay.due_at,stay.ready_delayed,min(future.arrival_date)
            FROM hotel.reservation stay
            LEFT JOIN hotel.reservation future ON future.sandbox_id=stay.sandbox_id
              AND future.room_no=stay.room_no AND future.status='CONFIRMED'
            WHERE stay.sandbox_id=#{s} AND stay.status='CHECKED_IN' AND stay.overdue
            GROUP BY stay.room_no,stay.due_at,stay.ready_delayed ORDER BY stay.room_no
            """)
    List<AiReadService.Overdue> overdue(String s);

    record TraceStep(
            java.time.LocalDateTime virtualAt, String actorType, String eventType, String result) {}

    @Select(
            """
            SELECT virtual_at,actor_type,event_type,result FROM hotel.ai_trace
            WHERE sandbox_id=#{s} AND reservation_no=#{no} ORDER BY seq
            """)
    List<TraceStep> trace(String s, String no);
}
