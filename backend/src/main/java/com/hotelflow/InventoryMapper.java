package com.hotelflow;

import static com.hotelflow.Hotel.*;

import org.apache.ibatis.annotations.*;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
interface InventoryMapper {
    @Select("SELECT * FROM hotel.product ORDER BY code")
    List<Product> products();

    @Select("SELECT * FROM hotel.product WHERE code=#{code}")
    Product product(String code);

    @Select("SELECT * FROM hotel.pricing_rule ORDER BY version DESC LIMIT 1")
    Rule rule();

    @Select("SELECT * FROM hotel.cancellation_policy WHERE code=#{code}")
    Policy policy(String code);

    String ROOMS =
            """
            SELECT r.room_no,r.product,st.occupancy_status,st.cleaning_status,st.facility_status,st.sale_status,
              EXISTS(SELECT 1 FROM hotel.room_assignment a
                WHERE a.sandbox_id=st.sandbox_id AND a.room_no=r.room_no AND a.active
                  AND a.reservation_no<>#{exclude} AND a.starts_at<#{end} AND a.ends_at>#{start}) AS reserved,
              EXISTS(SELECT 1 FROM hotel.reservation b
                WHERE b.sandbox_id=st.sandbox_id AND b.room_no=r.room_no AND b.status='CHECKED_IN'
                  AND b.overdue AND b.reservation_no<>#{exclude}) AS delayed
            FROM hotel.room_runtime_state st JOIN hotel.room r ON st.room_no=r.room_no
            WHERE st.sandbox_id=#{s} AND (#{product}='' OR r.product=#{product})
            ORDER BY r.room_no
            """;

    @Select(ROOMS)
    List<Room> rooms(
            String s, String product, LocalDateTime start, LocalDateTime end, String exclude);

    @Select(ROOMS + " FOR UPDATE OF st")
    List<Room> lockRooms(
            String s, String product, LocalDateTime start, LocalDateTime end, String exclude);

    @Update(
            """
            UPDATE hotel.room_runtime_state SET occupancy_status=#{occupancy}, cleaning_status=#{cleaning}
            WHERE sandbox_id=#{s} AND room_no=#{room}
            """)
    void state(String s, int room, String occupancy, String cleaning);

    @Update(
            """
            UPDATE hotel.room_runtime_state SET facility_status=#{facility},sale_status=#{sale}
            WHERE sandbox_id=#{s} AND room_no=#{room}
            """)
    int facility(String s, int room, String facility, String sale);

    @Insert(
            """
            INSERT INTO hotel.room_assignment(sandbox_id,reservation_no,room_no,starts_at,ends_at)
            VALUES(#{s},#{no},#{room},#{start},#{end})
            """)
    void assign(String s, String no, int room, LocalDateTime start, LocalDateTime end);

    @Update(
            "UPDATE hotel.room_assignment SET active=false WHERE sandbox_id=#{s} AND"
                + " reservation_no=#{no} AND active")
    void release(String s, String no);

    @Select(
            "SELECT starts_at FROM hotel.room_assignment WHERE sandbox_id=#{s} AND"
                + " reservation_no=#{no} AND active")
    LocalDateTime activeStart(String s, String no);

    @Select(
            """
            SELECT reservation_no,room_no,starts_at,ends_at,active FROM hotel.room_assignment
            WHERE sandbox_id=#{s} AND active ORDER BY starts_at,room_no
            """)
    List<Assignment> calendar(String s);
}
