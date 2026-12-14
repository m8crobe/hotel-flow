package com.hotelflow;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.UUID;

class SandboxMigrationTests {
    @Test
    void upgradingAnExistingDatabaseExtendsOnlyLiveSessions() {
        try (var db =
                new PostgreSQLContainer<>("postgres:17-alpine")
                        .withPassword(UUID.randomUUID().toString())) {
            db.start();
            var source =
                    new DriverManagerDataSource(
                            db.getJdbcUrl(), db.getUsername(), db.getPassword());
            var sql = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).target("3").load().migrate();
            sql.update(
                    """
                    INSERT INTO hotel.sandbox(sandbox_id,token_hash,hotel_name,virtual_now,seed,last_active_at,expires_at)
                    SELECT id,id,'이전 호텔',timestamp '2026-06-18 15:00',1,now()-age,now()-age+interval '24 hours'
                    FROM (VALUES ('live',interval '23 hours'),('expired',interval '25 hours')) sessions(id,age)
                    """);
            Flyway.configure().dataSource(source).load().migrate();
            assertThat(
                            sql.queryForObject(
                                    """
                                    SELECT expires_at-last_active_at=interval '336 hours' FROM hotel.sandbox WHERE sandbox_id='live'
                                    """,
                                    Boolean.class))
                    .isTrue();
            assertThat(
                            sql.queryForObject(
                                    """
                                    SELECT expires_at<=clock_timestamp() FROM hotel.sandbox WHERE sandbox_id='expired'
                                    """,
                                    Boolean.class))
                    .isTrue();
        }
    }
}
