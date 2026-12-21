package com.hotelflow;

import static com.hotelflow.Hotel.*;

import org.apache.ibatis.annotations.*;

import java.time.LocalDateTime;

@Mapper
interface SandboxMapper {
    String COLUMNS = "sandbox_id,hotel_name,virtual_now,seed,sim_state,sim_speed";

    @Insert(
            """
            INSERT INTO hotel.sandbox(sandbox_id,token_hash,hotel_name,virtual_now,seed,initialized_on,last_active_at,expires_at)
            VALUES(#{box.sandboxId},#{hash},#{box.hotelName},#{box.virtualNow},#{box.seed},#{box.virtualNow}::date,
                   statement_timestamp(),statement_timestamp()+#{ttl}*interval '1 second')
            """)
    void create(Sandbox box, String hash, long ttl);

    @Insert(
            "INSERT INTO hotel.room_runtime_state(sandbox_id,room_no) SELECT #{s},room_no FROM"
                    + " hotel.room")
    void rooms(String s);

    @Insert(
            """
            INSERT INTO hotel.virtual_staff(sandbox_id,staff_id,role)
            SELECT #{s},n,CASE WHEN n=0 THEN 'FRONT' ELSE 'HOUSEKEEPING' END FROM generate_series(0,#{count}) n
            """)
    void staff(String s, int count);

    // A stable statement with two parameters even for a leap year.
    @Insert(
            """
            INSERT INTO hotel.simulation_daily_history
                (sandbox_id, day, occupied, payments, refunds, reservations, cancelled, no_shows, room_revenue, fee_revenue)
            SELECT #{s}, day, occupied, payments, refunds, reservations, cancelled, "noShows", "roomRevenue", "feeRevenue"
            FROM jsonb_to_recordset(#{days}::jsonb) AS d(
                day date, occupied int, payments bigint, refunds bigint,
                reservations int, cancelled int, "noShows" int, "roomRevenue" bigint, "feeRevenue" bigint)
            """)
    void archive(String s, String days);

    @Select("SELECT next_event FROM hotel.sandbox WHERE sandbox_id=#{s}")
    long eventRevision(String s);

    @Update("UPDATE hotel.sandbox SET tick_at=clock_timestamp() WHERE sandbox_id=#{s}")
    void anchor(String s);

    @Select(
            value =
                    """
                    WITH locked AS (
                        SELECT sandbox_id FROM hotel.sandbox WHERE token_hash=#{hash} FOR UPDATE SKIP LOCKED
                    ), activity AS MATERIALIZED (
                        SELECT sandbox_id, clock_timestamp() AS at_time FROM locked
                    )
                    UPDATE hotel.sandbox s SET tick_at=CASE WHEN s.tick_at IS NULL OR
                      s.last_active_at+interval '60 seconds'<=a.at_time THEN a.at_time ELSE s.tick_at END,
                      last_active_at=a.at_time, expires_at=a.at_time+#{ttl}*interval '1 second'
                    FROM activity a WHERE s.sandbox_id=a.sandbox_id AND s.expires_at>a.at_time
                    RETURNING s.sandbox_id
                    """,
            affectData = true)
    String touch(String hash, long ttl);

    // During a jump, authenticate against committed state without queueing behind the clock.
    @Select(
            "SELECT sandbox_id FROM hotel.sandbox WHERE token_hash=#{hash} AND"
                    + " expires_at>clock_timestamp()")
    String activeSession(String hash);

    @Update(
            """
            WITH active AS MATERIALIZED (
              SELECT sandbox_id FROM hotel.sandbox WHERE sandbox_id=#{s} FOR UPDATE SKIP LOCKED
            ), beat AS MATERIALIZED (
              SELECT sandbox_id,clock_timestamp() AS at_time FROM active
            )
            UPDATE hotel.sandbox s SET last_active_at=b.at_time,expires_at=b.at_time+#{ttl}*interval '1 second',
              tick_at=coalesce(s.tick_at,b.at_time)
            FROM beat b WHERE s.sandbox_id=b.sandbox_id AND s.expires_at>b.at_time
            """)
    int keepAlive(String s, long ttl);

    @Select(
            "SELECT "
                    + COLUMNS
                    + " FROM hotel.sandbox WHERE sandbox_id=#{s} AND expires_at>clock_timestamp()")
    Sandbox get(String s);

    @Select(
            "SELECT "
                    + COLUMNS
                    + " FROM hotel.sandbox WHERE sandbox_id=#{s} AND expires_at>clock_timestamp()"
                    + " FOR UPDATE")
    Sandbox lock(String s);

    @Update("UPDATE hotel.sandbox SET hotel_name=#{name} WHERE sandbox_id=#{s}")
    void rename(String s, String name);

    @Update("UPDATE hotel.sandbox SET virtual_now=#{at} WHERE sandbox_id=#{s}")
    void clock(String s, LocalDateTime at);

    @Select(
            value =
                    "UPDATE hotel.sandbox SET next_reservation=next_reservation+1 WHERE"
                            + " sandbox_id=#{s} RETURNING next_reservation",
            affectData = true)
    long nextNo(String s);

    // Serialize admissions and cleanup across server instances. Separate statements give
    // READ COMMITTED a fresh snapshot after the previous admission commits.
    @Select("SELECT 1 FROM pg_advisory_xact_lock(724319, 1)")
    int lockAdmissions();

    @Delete("DELETE FROM hotel.sandbox WHERE expires_at <= statement_timestamp()")
    int purgeExpired();

    @Delete(
            "DELETE FROM hotel.sandbox WHERE sandbox_id=#{s} AND expires_at >"
                    + " statement_timestamp()")
    int removeCurrent(String s);

    @Select("SELECT count(*) FROM hotel.sandbox")
    int count();

    // Only lock the bounded population when over capacity. Re-sort after acquiring locks
    // so a concurrent refresh cannot cause a recently used session to be evicted.
    @Delete(
            """
            WITH locked AS MATERIALIZED (
                SELECT sandbox_id,last_active_at FROM hotel.sandbox ORDER BY sandbox_id FOR UPDATE
            ), victims AS (
                SELECT sandbox_id FROM locked ORDER BY last_active_at DESC,sandbox_id DESC OFFSET #{keep}
            )
            DELETE FROM hotel.sandbox s USING victims v WHERE s.sandbox_id=v.sandbox_id
            """)
    int trimTo(int keep);
}
