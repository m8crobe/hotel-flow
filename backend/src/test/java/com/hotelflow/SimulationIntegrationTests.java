package com.hotelflow;

import static com.hotelflow.Hotel.*;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "hotel.seed-groups=0", "hotel.simulation.tick-ms=100",
                    "hotel.initial-time=2026-06-18T15:00:00",
            "hotel.housekeepers=2", "hotel.simulation.auto=true", "hotel.simulation.guests=true"
        })
@DirtiesContext
class SimulationIntegrationTests {
    static final PostgreSQLContainer<?> db =
            new PostgreSQLContainer<>("postgres:17-alpine")
                    .withPassword(UUID.randomUUID().toString());

    @TestConfiguration
    static class DBLifecycle {
        @Bean(destroyMethod = "stop")
        PostgreSQLContainer<?> postgresTestDB() {
            return db;
        }
    }

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        db.start();
        registry.add("spring.datasource.url", db::getJdbcUrl);
        registry.add("spring.datasource.username", db::getUsername);
        registry.add("spring.datasource.password", db::getPassword);
    }

    @LocalServerPort int port;
    @Autowired SandboxService sessions;
    @Autowired SandboxMapper boxes;
    @Autowired SimulationMapper timers;
    @Autowired OperationsMapper ops;
    @Autowired BookingMapper bookings;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate sql;
    @Autowired ObjectMapper json;
    final HttpClient client = HttpClient.newHttpClient();
    final LocalDate day = LocalDate.of(2026, 6, 18);

    @AfterEach
    void stopClients() {
        client.close();
        sql.update("UPDATE hotel.sandbox SET sim_state='PAUSED'");
    }

    Session fixture(long seed, int speed) {
        return tx.execute(
                status -> {
                    var sample = sessions.create(new CreateSandbox(null, seed));
                    timers.mode(id(sample), "PAUSED", speed);
                    return sample;
                });
    }

    String id(Session session) {
        return session.sandbox().sandboxId();
    }

    HttpRequest.Builder request(Session session, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/" + path))
                .timeout(Duration.ofSeconds(35))
                .header("X-Sandbox-Token", session.token());
    }

    HttpResponse<String> send(Session session, String path, Object body) throws Exception {
        var req =
                request(session, path)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("Content-Type", "application/json")
                        .POST(
                                body == null
                                        ? HttpRequest.BodyPublishers.noBody()
                                        : HttpRequest.BodyPublishers.ofString(
                                                json.writeValueAsString(body)))
                        .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }

    JsonNode post(Session session, String path, Object body) throws Exception {
        var res = send(session, path, body);
        assertThat(res.statusCode())
                .as(path + " " + (res.statusCode() == 200 ? "" : res.body()))
                .isEqualTo(200);
        return json.readTree(res.body());
    }

    Request room(String product, int room, int offset, int nights) {
        return new Request(
                product,
                day.plusDays(offset),
                day.plusDays(offset + nights),
                1,
                room,
                null,
                null,
                null);
    }

    List<String> actions(String s) {
        return sql.queryForList(
                """
                SELECT concat_ws('|',virtual_at,reservation_no,actor_type,event_type,result,after_data)
                FROM hotel.domain_event_log WHERE sandbox_id=? AND event_type<>'CLOCK_CHANGED' ORDER BY seq
                """,
                String.class,
                s);
    }

    @Test
    void sameSeedSameActionsAcrossClockPartitionsAndUserStayIsPreserved() throws Exception {
        var a = fixture(191L, 1);
        var b = fixture(191L, 360);
        for (var session : List.of(a, b)) {
            post(session, "walk-ins", room("STE-F", 701, 0, 1));
            post(session, "reservations", room("STD-T", 201, 0, 2));
        }
        post(a, "simulation/advance", Map.of("minutes", 2880));
        post(b, "simulation/next-day", null);
        post(b, "simulation/advance", Map.of("minutes", 1440));
        post(b, "simulation/advance", Map.of("minutes", 360));
        assertThat(actions(id(a))).containsExactlyElementsOf(actions(id(b)));
        assertThat(bookings.all(id(a))).containsExactlyElementsOf(bookings.all(id(b)));
        var own = bookings.all(id(a)).stream().filter(r -> r.actorType() == Actor.USER).toList();
        assertThat(own).hasSize(2);
        assertThat(own.getFirst().overdue()).isTrue();
        assertThat(own.getFirst().status()).isEqualTo(Status.CHECKED_IN);
        assertThat(own.getLast().status()).isEqualTo(Status.NO_SHOW);
        assertThat(bookings.all(id(a)))
                .anyMatch(
                        r ->
                                r.actorType() == Actor.VIRTUAL_GUEST
                                        && r.status() == Status.COMPLETED);
        assertThat(ops.trace(id(a), own.getFirst().reservationNo()))
                .noneMatch(e -> e.actorType() == Actor.VIRTUAL_GUEST);
        assertThat(ops.next(id(a))).isAfter(boxes.get(id(a)).virtualNow());
    }

    @Test
    void presetBuildsRealDeskAndCleaningQueuesThenResolvesDelays() throws Exception {
        var a = fixture(1234L, 60);
        var s = id(a);
        var preset = post(a, "simulation/presets/cleaning-bottleneck", null);
        assertThat(preset.get("rooms").size()).isEqualTo(3);
        post(a, "simulation/advance", Map.of("target", "2026-06-20T15:00:00"));
        assertThat(ops.tasks(s))
                .filteredOn(t -> t.status().equals("IN_PROGRESS"))
                .hasSize(2)
                .extracting(Task::staffId)
                .doesNotHaveDuplicates();
        assertThat(ops.tasks(s)).anyMatch(t -> t.status().equals("WAITING"));
        assertThat(bookings.get(s, "R000002").readyDelayed()).isTrue();
        assertThat(ops.trace(s, "R000001"))
                .extracting(Trace::eventType)
                .containsSubsequence(
                        "ARRIVED",
                        "FRONT_STARTED",
                        "FRONT_DONE",
                        "CHECK_IN",
                        "OVERDUE",
                        "CHECK_OUT",
                        "CLEANING_QUEUED");
        assertThat(
                        sql.queryForObject(
                                "SELECT count(*) FROM hotel.virtual_staff WHERE sandbox_id=? AND"
                                    + " role='FRONT' AND status='BUSY'",
                                Integer.class,
                                s))
                .isOne();
        post(a, "simulation/advance", Map.of("minutes", 120));
        assertThat(bookings.get(s, "R000006").status()).isEqualTo(Status.CHECKED_IN);
        assertThat(ops.trace(s, "R000002"))
                .extracting(Trace::eventType)
                .containsSubsequence("READY_DELAYED", "ARRIVED", "ROOM_READY", "CHECK_IN");
        assertThat(
                        sql.queryForList(
                                "SELECT DISTINCT actor_type FROM hotel.domain_event_log WHERE"
                                    + " sandbox_id=?",
                                String.class,
                                s))
                .containsExactlyInAnyOrder("USER", "VIRTUAL_GUEST", "VIRTUAL_STAFF", "SYSTEM");
        assertThat(ops.trace(s, "R000001"))
                .allMatch(
                        t ->
                                switch (t.eventType()) {
                                    case "CHECK_OUT", "CHECK_IN" ->
                                            t.actorType() == Actor.VIRTUAL_GUEST;
                                    case "CLEANING_STARTED", "CLEANING_DONE", "FRONT_STARTED" ->
                                            t.actorType() == Actor.VIRTUAL_STAFF;
                                    case "OVERDUE", "CLEANING_QUEUED" ->
                                            t.actorType() == Actor.SYSTEM;
                                    default -> true;
                                });
    }

    @Test
    void concurrentLiveHttpCommandsDoNotStopTheAutomaticClock() throws Exception {
        Session a =
                tx.execute(
                        status -> {
                            var created = sessions.create(new CreateSandbox(null, 18L));
                            ops.plan(
                                    id(created),
                                    created.sandbox().virtualNow().plusSeconds(1),
                                    30,
                                    "test-demand",
                                    "DEMAND",
                                    null,
                                    null);
                            return created;
                        });
        String s = id(a);
        await().atMost(Duration.ofSeconds(6))
                .until(() -> boxes.get(s).virtualNow().isAfter(a.sandbox().virtualNow()));
        assertThat(actions(s)).anyMatch(e -> e.contains("VIRTUAL_GUEST"));
        var toEnter =
                post(a, "reservations", room("STD-D", 101, 0, 1)).get("reservationNo").asText();
        var toCancel =
                post(a, "reservations", room("STD-D", 102, 0, 1)).get("reservationNo").asText();
        var toExit = post(a, "walk-ins", room("DLX-D", 301, 0, 1)).get("reservationNo").asText();
        var toExtend = post(a, "walk-ins", room("DLX-T", 401, 0, 1)).get("reservationNo").asText();
        List<Callable<JsonNode>> calls =
                List.of(
                        () -> post(a, "reservations/" + toEnter + "/check-in", null),
                        () -> post(a, "reservations/" + toCancel + "/cancel", null),
                        () -> post(a, "reservations/" + toExit + "/check-out", null),
                        () ->
                                post(
                                        a,
                                        "reservations/" + toExtend + "/extend",
                                        Map.of("departure", "2026-06-20")),
                        () -> post(a, "reservations", room("STD-T", 203, 0, 1)),
                        () -> post(a, "walk-ins", room("DLX-F", 501, 0, 1)));
        var gate = new CyclicBarrier(calls.size());
        try (var pool = Executors.newFixedThreadPool(calls.size())) {
            List<Future<JsonNode>> work = new ArrayList<>();
            for (var call : calls)
                work.add(
                        pool.submit(
                                () -> {
                                    gate.await(5, TimeUnit.SECONDS);
                                    return call.call();
                                }));
            for (var result : work) result.get(15, TimeUnit.SECONDS);
        }
        assertThat(send(a, "reservations", room("STD-D", 101, 0, 1)).statusCode()).isEqualTo(409);
        var at = boxes.get(s).virtualNow();
        await().atMost(Duration.ofSeconds(6)).until(() -> boxes.get(s).virtualNow().isAfter(at));
        assertThat(boxes.get(s).simState()).isEqualTo("RUNNING");
        assertThat(bookings.get(s, toCancel).status()).isEqualTo(Status.CANCELLED);
        assertThat(bookings.get(s, toExtend).dueAt()).isEqualTo(day.plusDays(2).atTime(11, 0));
        assertThat(bookings.get(s, toEnter).status()).isEqualTo(Status.CHECKED_IN);
        assertThat(bookings.get(s, toExit).status()).isEqualTo(Status.COMPLETED);
        assertThat(
                        sql.queryForObject(
                                """
                                SELECT count(*) FROM hotel.room_runtime_state st
                                WHERE sandbox_id=? AND (occupancy_status='OCCUPIED') IS DISTINCT FROM
                                EXISTS(SELECT 1 FROM hotel.reservation r WHERE r.sandbox_id=st.sandbox_id
                                    AND r.room_no=st.room_no AND r.status='CHECKED_IN')
                                """,
                                Integer.class,
                                s))
                .isZero();
        assertThat(actions(s))
                .noneMatch(e -> e.contains("SIMULATION_FAULT") || e.contains("PAUSED"));
    }

    @Test
    void inactiveClockSleepsUntilNextAuthenticatedRequestWithoutCatchingUp() throws Exception {
        var session = fixture(135L, 60);
        var s = id(session);
        var start = boxes.get(s).virtualNow();
        sql.update(
                """
                UPDATE hotel.sandbox SET sim_state='RUNNING',tick_at=now()-interval '2 minutes',
                last_active_at=now()-interval '2 minutes' WHERE sandbox_id=?
                """,
                s);
        await().atMost(Duration.ofSeconds(5)).until(() -> timers.window(s).anchor() == null);
        assertThat(timers.running()).doesNotContain(s);
        assertThat(boxes.get(s).virtualNow()).isEqualTo(start);
        assertThat(
                        client.send(
                                        request(session, "sandboxes/current").GET().build(),
                                        HttpResponse.BodyHandlers.discarding())
                                .statusCode())
                .isEqualTo(200);
        await().atMost(Duration.ofSeconds(5)).until(() -> boxes.get(s).virtualNow().isAfter(start));
        assertThat(boxes.get(s).virtualNow()).isBefore(start.plusMinutes(10));
    }
}
