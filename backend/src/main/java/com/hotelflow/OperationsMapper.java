package com.hotelflow;

import static com.hotelflow.Hotel.*;

import org.apache.ibatis.annotations.*;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
interface OperationsMapper {
    @Insert(
            """
            INSERT INTO hotel.scheduled_event(sandbox_id,reservation_no,kind,due_at)
            VALUES(#{s},#{no},#{kind},#{at})
            ON CONFLICT(sandbox_id,reservation_no,kind) DO UPDATE SET due_at=excluded.due_at
            """)
    void schedule(String s, String no, String kind, LocalDateTime at);

    @Delete("DELETE FROM hotel.scheduled_event WHERE sandbox_id=#{s} AND reservation_no=#{no}")
    int unschedule(String s, String no);

    @Select(
            """
            SELECT reservation_no,kind,due_at FROM hotel.scheduled_event
            WHERE sandbox_id=#{s} AND due_at<=#{at} ORDER BY due_at,reservation_no
            """)
    List<Scheduled> due(String s, LocalDateTime at);

    @Select(
            """
            SELECT min(at) FROM (
              SELECT due_at AS at FROM hotel.scheduled_event WHERE sandbox_id=#{s}
              UNION ALL SELECT expected_end FROM hotel.cleaning_task WHERE sandbox_id=#{s} AND status='IN_PROGRESS'
              UNION ALL SELECT expected_start FROM hotel.cleaning_task WHERE sandbox_id=#{s} AND status='WAITING'
                AND EXISTS(SELECT 1 FROM hotel.virtual_staff WHERE sandbox_id=#{s} AND role='HOUSEKEEPING' AND status='IDLE')
            ) times
            """)
    LocalDateTime next(String s);

    @Insert(
            """
            INSERT INTO hotel.cleaning_task(sandbox_id,reservation_no,room_no,status,priority,minutes,
              queued_at,expected_start,expected_end)
            VALUES(#{c.s},#{r.reservationNo},#{r.roomNo},'WAITING',#{priority},#{r.cleaningMinutes},#{c.now},
              #{c.now}+interval '1 minute',#{c.now}+(1+#{r.cleaningMinutes})*interval '1 minute')
            """)
    void enqueue(Context c, Reservation r, int priority);

    @Select(
            """
            SELECT task_id,reservation_no,room_no,staff_id,status,priority,minutes,queued_at,expected_start,expected_end
            FROM hotel.cleaning_task WHERE sandbox_id=#{s} AND status<>'DONE'
            ORDER BY priority,queued_at,task_id
            """)
    List<Task> tasks(String s);

    @Select(
            """
            SELECT staff_id FROM hotel.virtual_staff WHERE sandbox_id=#{s} AND role='HOUSEKEEPING'
            AND status='IDLE' ORDER BY staff_id LIMIT 1 FOR UPDATE
            """)
    Integer availableStaff(String s);

    @Update(
            "UPDATE hotel.virtual_staff SET status=#{status} WHERE sandbox_id=#{s} AND"
                    + " staff_id=#{id}")
    void staff(String s, int id, String status);

    @Update(
            """
            UPDATE hotel.cleaning_task SET staff_id=#{id},status='IN_PROGRESS',expected_start=#{now},
              expected_end=#{now}+minutes*interval '1 minute' WHERE sandbox_id=#{s} AND task_id=#{task}
            """)
    void start(String s, long task, int id, LocalDateTime now);

    @Update(
            "UPDATE hotel.cleaning_task SET status='DONE' WHERE sandbox_id=#{s} AND"
                    + " task_id=#{task}")
    void finish(String s, long task);

    @Select(
            value =
                    """
                    WITH counter AS (
                      UPDATE hotel.sandbox SET next_event=next_event+1 WHERE sandbox_id=#{c.s} RETURNING next_event
                    )
                    INSERT INTO hotel.domain_event_log(sandbox_id,seq,reservation_no,virtual_at,actor_type,event_type,
                      before_data,after_data,result,screen_key,correlation_id)
                    SELECT #{c.s},next_event,#{no},#{c.now},#{c.actor},#{event},#{before}::jsonb,#{after}::jsonb,
                           #{result},#{screen},#{c.key} FROM counter RETURNING seq
                    """,
            affectData = true)
    long log(
            Context c,
            String no,
            String event,
            String before,
            String after,
            String result,
            String screen);

    @Insert(
            "INSERT INTO hotel.process_trace(sandbox_id,reservation_no,seq)"
                    + " VALUES(#{s},#{no},#{seq})")
    void step(String s, String no, long seq);

    String EVENT =
            """
            SELECT e.seq,e.reservation_no,e.virtual_at,e.actor_type,e.event_type,e.before_data::text,
                e.after_data::text,e.result,e.screen_key,e.correlation_id FROM hotel.domain_event_log e
            """;

    @Select(
            EVENT
                    + """
                    JOIN hotel.process_trace t ON t.sandbox_id=e.sandbox_id AND t.seq=e.seq
                    WHERE e.sandbox_id=#{s} AND t.reservation_no=#{no} ORDER BY e.seq
                    """)
    List<Trace> trace(String s, String no);

    @Select(
            EVENT
                    + " WHERE e.sandbox_id=#{s} AND e.seq>#{after} AND (CAST(#{actor} AS text) IS"
                    + " NULL OR e.actor_type=#{actor}) ORDER BY e.seq LIMIT 200")
    List<Trace> eventsByActor(String s, long after, Actor actor);

    default List<Trace> events(String s, long after) {
        return eventsByActor(s, after, null);
    }

    @Select(
            "SELECT fingerprint,response::text FROM hotel.command_receipt WHERE sandbox_id=#{s} AND"
                    + " request_key=#{key}")
    Receipt receipt(String s, String key);

    @Insert(
            """
            INSERT INTO hotel.command_receipt(sandbox_id,request_key,fingerprint,response)
            VALUES(#{s},#{key},#{fingerprint},#{response}::jsonb)
            """)
    void remember(String s, String key, String fingerprint, String response);
}
