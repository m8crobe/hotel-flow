package com.hotelflow;

import org.apache.ibatis.annotations.*;

import java.time.Instant;
import java.util.List;

@Mapper
interface SimulationMapper {
    record Window(Instant anchor, Instant through, boolean expired) {}

    @Select(
            """
            SELECT sandbox_id FROM hotel.sandbox
            WHERE sim_state='RUNNING' AND tick_at IS NOT NULL AND expires_at>statement_timestamp()
            ORDER BY tick_at
            """)
    List<String> running();

    @Select(
            """
            SELECT sandbox_id,hotel_name,virtual_now,seed,sim_state,sim_speed
            FROM hotel.sandbox WHERE sandbox_id=#{s} AND sim_state='RUNNING'
              AND tick_at IS NOT NULL AND expires_at>statement_timestamp()
            FOR UPDATE SKIP LOCKED
            """)
    Hotel.Sandbox claim(String s);

    @Select(
            """
            SELECT tick_at,least(statement_timestamp(),last_active_at+interval '60 seconds'),
                last_active_at+interval '60 seconds'<=statement_timestamp()
            FROM hotel.sandbox WHERE sandbox_id=#{s}
            """)
    Window window(String s);

    @Update("UPDATE hotel.sandbox SET tick_at=#{at} WHERE sandbox_id=#{s}")
    void anchor(String s, Instant at);

    @Update(
            """
            UPDATE hotel.sandbox SET sim_state=#{state},sim_speed=#{speed},tick_at=clock_timestamp()
            WHERE sandbox_id=#{s}
            """)
    void mode(String s, String state, double speed);

    @Update(
            "UPDATE hotel.sandbox SET simulation_started=true WHERE sandbox_id=#{s} AND NOT"
                + " simulation_started")
    int start(String s);
}
