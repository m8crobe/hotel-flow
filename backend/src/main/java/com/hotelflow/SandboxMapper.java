package com.hotelflow;

import static com.hotelflow.Hotel.*;

import org.apache.ibatis.annotations.*;

import java.time.LocalDateTime;

@Mapper
interface SandboxMapper {
    String COLUMNS = "sandbox_id,hotel_name,virtual_now,seed";

    @Insert(
            """
            INSERT INTO hotel.sandbox(sandbox_id,token_hash,hotel_name,virtual_now,seed,expires_at)
            VALUES(#{box.sandboxId},#{hash},#{box.hotelName},#{box.virtualNow},#{box.seed},
                   clock_timestamp()+#{ttl}*interval '1 minute')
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

    @Select(
            value =
                    """
                    UPDATE hotel.sandbox SET last_active_at=clock_timestamp(), expires_at=clock_timestamp()+#{ttl}*interval '1 minute'
                    WHERE token_hash=#{hash} AND expires_at>clock_timestamp() RETURNING sandbox_id
                    """,
            affectData = true)
    String touch(String hash, long ttl);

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

    @Delete(
            """
            DELETE FROM hotel.sandbox WHERE sandbox_id IN (
              SELECT sandbox_id FROM hotel.sandbox WHERE expires_at<=clock_timestamp()
              ORDER BY expires_at LIMIT 50 FOR UPDATE SKIP LOCKED
            ) AND expires_at<=clock_timestamp()
            """)
    int purge();
}
