package com.hotelflow;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/** Fill only missing V13 breakdowns. Never replace recorded activity or create reservations. */
@Component
record ArchiveReplay(JdbcTemplate db, InventoryMapper inventory, History history)
        implements ApplicationRunner {
    @Override
    public void run(ApplicationArguments arguments) {
        var boxes = db.query("""
                SELECT sandbox_id, hotel_name, initialized_on, seed FROM hotel.sandbox b
                WHERE EXISTS (SELECT 1 FROM hotel.simulation_daily_history h
                              WHERE h.sandbox_id=b.sandbox_id AND h.room_revenue IS NULL)
                """, (rs, i) -> new Hotel.Sandbox(rs.getString(1), rs.getString(2),
                        rs.getObject(3, LocalDate.class).atStartOfDay(), rs.getLong(4), "PAUSED", 1));
        for (var box : boxes) {
            var days = HistoricalDay.generate(box, inventory, box.virtualNow().toLocalDate().minusDays(3));
            db.update("""
                    UPDATE hotel.simulation_daily_history h
                    SET room_revenue=d."roomRevenue", fee_revenue=d."feeRevenue"
                    FROM jsonb_to_recordset(?::jsonb) AS d(day date, occupied int, payments bigint,
                        refunds bigint, reservations int, cancelled int, "noShows" int,
                        "roomRevenue" bigint, "feeRevenue" bigint)
                    WHERE h.sandbox_id=? AND h.room_revenue IS NULL AND h.day=d.day
                      AND (h.occupied,h.payments,h.refunds,h.reservations,h.cancelled,h.no_shows)
                        = (d.occupied,d.payments,d.refunds,d.reservations,d.cancelled,d."noShows")
                    """, history.encode(days), box.sandboxId());
        }
    }
}
