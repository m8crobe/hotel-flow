package com.hotelflow;

import static com.hotelflow.Hotel.*;

import org.apache.ibatis.annotations.*;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
interface OperationsMapper {
    @Insert(
            """
            INSERT INTO hotel.simulation_event(sandbox_id,due_at,priority,event_key,kind,reservation_no,argument)
            VALUES(#{s},#{at},#{priority},#{key},#{kind},#{no},#{arg})
            ON CONFLICT(sandbox_id,event_key) DO UPDATE SET due_at=excluded.due_at,priority=excluded.priority,
                kind=excluded.kind,reservation_no=excluded.reservation_no,argument=excluded.argument
            """)
    void plan(
            String s,
            LocalDateTime at,
            int priority,
            String key,
            String kind,
            String no,
            String arg);

    default void schedule(String s, String no, String kind, LocalDateTime at) {
        plan(s, at, 20, "policy/" + no, kind, no, null);
    }

    @Update(
            "UPDATE hotel.simulation_event SET due_at=#{at} WHERE sandbox_id=#{s} AND"
                + " event_key='user/'||#{no} AND kind='USER_EXIT'")
    void moveExit(String s, String no, LocalDateTime at);

    default void delayedExit(String s, String no, LocalDateTime due) {
        plan(s, due.plusHours(1), 40, "user/" + no, "USER_EXIT", no, null);
    }

    @Select(
            "SELECT argument FROM hotel.simulation_event WHERE sandbox_id=#{s} AND"
                    + " event_key='user/'||#{no} AND kind='USER_ARRIVAL'")
    String arrivalOptions(String s, String no);

    @Delete("DELETE FROM hotel.simulation_event WHERE sandbox_id=#{s} AND event_key='user/'||#{no}")
    int clearUserPlan(String s, String no);

    @Delete(
            "DELETE FROM hotel.simulation_event WHERE sandbox_id=#{s} AND"
                    + " event_key='policy/'||#{no}")
    int unschedule(String s, String no);

    @Select(
            "SELECT due_at FROM hotel.simulation_event WHERE sandbox_id=#{s} ORDER BY"
                    + " due_at,priority,seq LIMIT 1")
    LocalDateTime next(String s);

    @Select(
            "SELECT EXISTS(SELECT 1 FROM hotel.simulation_event WHERE sandbox_id=#{s} AND"
                    + " event_key=#{key})")
    boolean hasPlan(String s, String key);

    // Caller holds the sandbox lock. DELETE and all domain effects roll back as one unit.
    @Select(
            value =
                    """
                    DELETE FROM hotel.simulation_event WHERE sandbox_id=#{s} AND seq=(
                      SELECT seq FROM hotel.simulation_event WHERE sandbox_id=#{s} AND due_at<=#{target}
                      ORDER BY due_at,priority,seq LIMIT 1
                    ) RETURNING seq,due_at,event_key,kind,reservation_no,argument
                    """,
            affectData = true)
    Scheduled take(String s, LocalDateTime target);

    @Select(
            affectData = true,
            value =
                    """
                    INSERT INTO hotel.cleaning_task(sandbox_id,reservation_no,room_no,status,priority,minutes,
                      queued_at,expected_start,expected_end)
                    VALUES(#{c.s},#{r.reservationNo},#{r.roomNo},'WAITING',#{priority},#{r.cleaningMinutes},#{c.now},
                      #{c.now}+interval '1 minute',#{c.now}+(1+#{r.cleaningMinutes})*interval '1 minute') RETURNING task_id
                    """)
    long enqueue(Context c, Reservation r, int priority);

    @Select(
            """
            SELECT task_id,reservation_no,room_no,staff_id,status,priority,minutes,queued_at,expected_start,expected_end
            FROM hotel.cleaning_task t WHERE t.sandbox_id=#{s} AND t.status<>'DONE'
            ORDER BY EXISTS (SELECT 1 FROM hotel.reservation r
                             WHERE r.sandbox_id=t.sandbox_id AND r.room_no=t.room_no
                               AND r.status='CONFIRMED' AND r.arrived_at IS NOT NULL) DESC,
                     (SELECT min(arrival_date) FROM hotel.reservation r
                      WHERE r.sandbox_id=t.sandbox_id AND r.room_no=t.room_no
                        AND r.status='CONFIRMED') NULLS LAST,
                     priority,queued_at,task_id
            """)
    List<Task> tasks(String s);

    @Select(
            """
            SELECT staff_id FROM hotel.virtual_staff WHERE sandbox_id=#{s} AND role='HOUSEKEEPING'
            AND status='IDLE' ORDER BY staff_id LIMIT 1 FOR UPDATE
            """)
    Integer availableStaff(String s);

    @Select(
            "SELECT staff_id FROM hotel.virtual_staff WHERE sandbox_id=#{s} AND role='FRONT' AND"
                    + " status='IDLE' ORDER BY staff_id LIMIT 1 FOR UPDATE")
    Integer availableFront(String s);

    @Select(
            "SELECT min(due_at) FROM hotel.simulation_event WHERE sandbox_id=#{s} AND"
                    + " kind='FRONT_DONE'")
    LocalDateTime frontAvailableAt(String s);

    @Select(
            "SELECT count(*) FROM hotel.virtual_staff WHERE sandbox_id=#{s} AND"
                    + " role='HOUSEKEEPING'")
    int housekeepers(String s);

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
