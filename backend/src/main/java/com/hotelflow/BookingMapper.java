package com.hotelflow;

import static com.hotelflow.Hotel.*;

import org.apache.ibatis.annotations.*;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
interface BookingMapper {
    String COLUMNS =
            """
            reservation_no,actor_type,guest_name,special_request,product,room_no,guest_count,
            extra_bed_applied,cleaning_minutes,arrival_date,due_at,guarantee_until,entered_at,exited_at,status,
            room_total,fees,price_snapshot::text,policy_code,cutoff_hour,penalty_pct,refundable,
            overdue,ready_delayed,arrived_at,recovered_from,room_provisional
            """;

    @Select(
            "SELECT "
                    + COLUMNS
                    + " FROM hotel.reservation WHERE sandbox_id=#{s} AND reservation_no=#{no}")
    Reservation get(String s, String no);

    @Select(
            "SELECT "
                    + COLUMNS
                    + " FROM hotel.reservation WHERE sandbox_id=#{s} ORDER BY reservation_no")
    List<Reservation> all(String s);

    @Select(
            "SELECT "
                    + COLUMNS
                    + " FROM hotel.reservation WHERE sandbox_id=#{s} AND room_no=#{room} "
                    + "AND status IN ('CONFIRMED','CHECKED_IN') ORDER BY arrival_date")
    List<Reservation> affected(String s, int room);

    @Insert(
            """
            INSERT INTO hotel.guest(sandbox_id,guest_id,actor_type,guest_name)
            VALUES(#{c.s},#{no},#{c.actor},#{name})
            """)
    void guest(Context c, String no, String name);

    @Insert(
            """
            INSERT INTO hotel.reservation(sandbox_id,reservation_no,guest_id,actor_type,guest_name,special_request,
              product,room_no,guest_count,extra_bed_applied,cleaning_minutes,arrival_date,due_at,guarantee_until,status,
              room_total,price_snapshot,policy_code,cutoff_hour,penalty_pct,refundable,recovered_from,room_provisional)
            VALUES(#{c.s},#{no},#{no},#{c.actor},#{name},NULLIF(btrim(#{r.specialRequest}),''),
              #{r.product},#{room},#{r.guestCount},#{q.extraBedApplied},#{q.cleaningMinutes},#{r.arrival},
              #{r.departure}+time '11:00',#{r.arrival}+interval '1 day 11 hours','CONFIRMED',
              #{q.total},jsonb_build_array(#{snapshot}::jsonb),#{p.code},#{p.cutoffHour},#{p.penaltyPct},#{p.refundable},#{from},#{provisional})
            """)
    void insert(
            Context c,
            String no,
            String name,
            Request r,
            int room,
            Quote q,
            String snapshot,
            Policy p,
            String from,
            boolean provisional);

    @Update(
            "UPDATE hotel.guest SET guest_name=#{name} WHERE sandbox_id=#{s} AND guest_id=(SELECT"
                    + " guest_id FROM hotel.reservation WHERE sandbox_id=#{s} AND"
                    + " reservation_no=#{no})")
    void renameGuest(String s, String no, String name);

    @Update(
            """
            UPDATE hotel.reservation SET product=#{r.product},room_no=#{room},room_provisional=#{provisional},
              guest_name=coalesce(#{r.guestName},guest_name),guest_count=#{r.guestCount},
              extra_bed_applied=#{q.extraBedApplied},cleaning_minutes=#{q.cleaningMinutes},
              special_request=NULLIF(btrim(#{r.specialRequest}),''),
              arrival_date=#{r.arrival},due_at=#{r.departure}+time '11:00',
              guarantee_until=#{r.arrival}+interval '1 day 11 hours',
              room_total=#{q.total},price_snapshot=price_snapshot||jsonb_build_array(#{snapshot}::jsonb),
              ready_delayed=false,arrived_at=CASE WHEN status='CONFIRMED' THEN NULL ELSE arrived_at END
            WHERE sandbox_id=#{s} AND reservation_no=#{no}
            """)
    void revise(
            String s,
            String no,
            Request r,
            int room,
            Quote q,
            String snapshot,
            boolean provisional);

    @Update(
            """
            UPDATE hotel.reservation SET status='CHECKED_IN',room_no=#{room},room_provisional=false,entered_at=#{now},arrived_at=coalesce(arrived_at,#{now}),
                ready_delayed=false,fees=fees+#{fee}
            WHERE sandbox_id=#{s} AND reservation_no=#{no}
            """)
    void enter(String s, String no, LocalDateTime now, int fee, int room);

    @Update(
            """
            UPDATE hotel.reservation SET status='COMPLETED',exited_at=#{now}
            WHERE sandbox_id=#{s} AND reservation_no=#{no}
            """)
    void exit(String s, String no, LocalDateTime now);

    @Update(
            """
            UPDATE hotel.reservation SET status=#{status},room_provisional=false,ready_delayed=false
            WHERE sandbox_id=#{s} AND reservation_no=#{no}
            """)
    void close(String s, String no, Status status);

    @Update(
            """
            UPDATE hotel.reservation SET due_at=#{due},fees=fees+#{fee},overdue=#{overdue}
            WHERE sandbox_id=#{s} AND reservation_no=#{no}
            """)
    void delay(String s, String no, LocalDateTime due, int fee, boolean overdue);

    @Update(
            """
            UPDATE hotel.reservation SET ready_delayed=true,arrived_at=coalesce(arrived_at,#{arrival})
            WHERE sandbox_id=#{s} AND reservation_no=#{no} AND status='CONFIRMED'
            """)
    void flag(String s, String no, LocalDateTime arrival);

    @Update(
            "UPDATE hotel.reservation SET arrived_at=#{at} WHERE sandbox_id=#{s} AND"
                + " reservation_no=#{no}")
    void arrived(String s, String no, LocalDateTime at);

    @Update(
            """
            UPDATE hotel.reservation SET ready_delayed=false
            WHERE sandbox_id=#{s} AND reservation_no=#{no} AND status='CONFIRMED'
            """)
    void ready(String s, String no);

    @Select(
            "SELECT EXISTS(SELECT 1 FROM hotel.reservation WHERE sandbox_id=#{s} AND"
                    + " recovered_from=#{no})")
    boolean recovered(String s, String no);

    @Insert(
            """
            INSERT INTO hotel.payment_transaction(sandbox_id,reservation_no,payment_key,kind,amount,paid_at)
            VALUES(#{c.s},#{no},#{key},#{kind},#{amount},#{c.now})
            """)
    void payment(Context c, String no, String key, String kind, long amount);

    @Select(
            """
            SELECT coalesce(sum(CASE WHEN kind='REFUND' THEN -amount ELSE amount END),0)
            FROM hotel.payment_transaction WHERE sandbox_id=#{s} AND reservation_no=#{no}
            """)
    long balance(String s, String no);

    @Select(
            """
            SELECT reservation_no,kind,amount,paid_at FROM hotel.payment_transaction
            WHERE sandbox_id=#{s} ORDER BY transaction_id
            """)
    List<Payment> ledger(String s);

    @Select(
            """
            SELECT count(*) AS rooms,count(*) FILTER(WHERE occupancy_status='OCCUPIED') AS occupied,
              avg((occupancy_status='OCCUPIED')::int)::float8 AS occupancy_rate,
              (SELECT coalesce(sum(CASE WHEN kind='REFUND' THEN -amount ELSE amount END),0)
                 FROM hotel.payment_transaction WHERE sandbox_id=#{s}
                   AND paid_at <= (SELECT virtual_now FROM hotel.sandbox WHERE sandbox_id=#{s}))
              + (SELECT coalesce(sum(payments-refunds),0) FROM hotel.simulation_daily_history
                 WHERE sandbox_id=#{s} AND day < (SELECT virtual_now::date FROM hotel.sandbox WHERE sandbox_id=#{s})) AS revenue,
              (SELECT count(*) FROM hotel.reservation WHERE sandbox_id=#{s}) AS reservations,
              (SELECT count(*) FROM hotel.reservation WHERE sandbox_id=#{s} AND status='CANCELLED') AS cancelled,
              (SELECT coalesce(avg((status='CANCELLED')::int),0)::float8 FROM hotel.reservation WHERE sandbox_id=#{s}) AS cancellation_rate
            FROM hotel.room_runtime_state WHERE sandbox_id=#{s}
            """)
    Metrics metrics(String s);
}
