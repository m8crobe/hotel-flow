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

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "hotel.simulation.stream.per-ip=2",
            "hotel.simulation.stream.poll=60ms",
            "hotel.simulation.stream.heartbeat=200ms",
            "hotel.simulation.stream.idle=2500ms",
            "hotel.seed-groups=0",
            "hotel.simulation.tick-ms=100",
            "hotel.initial-time=2026-06-18T15:00:00",
            "hotel.housekeepers=2",
            "hotel.simulation.auto=true",
            "hotel.simulation.guests=true"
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
    @Autowired BookingService service;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate sql;
    @Autowired ObjectMapper json;
    final HttpClient client = HttpClient.newHttpClient();
    final LocalDate day = LocalDate.of(2026, 6, 18);

    @AfterEach
    void stopClients() {
        client.shutdownNow();
        sql.update("UPDATE hotel.sandbox SET sim_state='PAUSED'");
    }

    Session fixture(long seed, double speed) {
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
        var b = fixture(191L, 3);
        var buttons = fixture(191L, 1);
        for (var session : List.of(a, b, buttons)) {
            post(session, "walk-ins", room("STE-F", 701, 0, 1));
            post(session, "reservations", room("STD-T", 201, 0, 2));
        }
        post(a, "simulation/advance", Map.of("minutes", 2880));
        post(b, "simulation/next-day", null);
        post(b, "simulation/advance", Map.of("minutes", 1440));
        post(b, "simulation/advance", Map.of("minutes", 360));
        for (int hours : List.of(6, 12, 24, 6)) {
            var before = boxes.get(id(buttons)).virtualNow();
            post(buttons, "simulation/advance", Map.of("minutes", hours * 60));
            assertThat(boxes.get(id(buttons)).virtualNow()).isEqualTo(before.plusHours(hours));
            assertThat(ops.next(id(buttons))).isAfter(before.plusHours(hours));
        }
        assertThat(actions(id(a))).containsExactlyElementsOf(actions(id(buttons)));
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
        var a = fixture(1234L, 1);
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
        // The first tick can be shorter than one virtual second. Wait through the planned demand.
        var firstDemand = a.sandbox().virtualNow().plusSeconds(1);
        await().atMost(Duration.ofSeconds(6))
                .until(() -> !boxes.get(s).virtualNow().isBefore(firstDemand));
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
        var session = fixture(135L, 1);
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
        assertThat(boxes.get(s).virtualNow()).isBefore(start.plusHours(2));
    }

    HttpRequest.Builder stream(Session session) {
        return request(session, "sandboxes/current/events/stream")
                .GET()
                .header("Accept", "text/event-stream");
    }

    @Test
    void septemberJumpRechecksBlockedRoomsWithoutRepeatingDeskWork() throws Exception {
        var hotel = fixture(96, 1);
        var s = id(hotel);
        var from = LocalDate.of(2026, 9, 3);
        tx.executeWithoutResult(
                status -> {
                    boxes.lock(s);
                    boxes.clock(s, from.atTime(13, 8));
                    timers.start(s); // Only the two explicit arrival plans in this fixture.
                    for (int room : List.of(101, 102)) {
                        var c =
                                new Context(
                                        s, from.atTime(13, 8), Actor.VIRTUAL_GUEST, "stay-" + room);
                        var request =
                                new Request(
                                        "STD-D", from, from.plusDays(3), 2, room, null, null, null);
                        var r = service.book(c, request, false, null);
                        ops.plan(
                                s,
                                from.atTime(15, 0),
                                30,
                                "ARRIVE/" + r.reservationNo(),
                                "ARRIVE",
                                r.reservationNo(),
                                null);
                    }
                });
        for (int room : List.of(101, 102)) {
            post(hotel, "operations/rooms/" + room + "/facility?broken=true", null);
        }
        post(hotel, "simulation/advance", Map.of("target", "2026-09-04T18:00:00"));
        for (String no : List.of("R000001", "R000002")) {
            assertThat(bookings.get(s, no).status()).isEqualTo(Status.CONFIRMED);
            assertThat(ops.trace(s, no))
                    .extracting(Trace::eventType)
                    .containsOnlyOnce("FRONT_STARTED", "FRONT_DONE", "CHECK_IN")
                    .doesNotContain("NO_SHOW");
        }
        post(hotel, "operations/rooms/101/facility?broken=false", null);
        post(hotel, "simulation/advance", Map.of("target", "2026-09-10T09:00:00"));
        assertThat(boxes.get(s).virtualNow()).isEqualTo(from.plusDays(7).atTime(9, 0));
        assertThat(bookings.get(s, "R000001").status()).isEqualTo(Status.COMPLETED);
        assertThat(ops.trace(s, "R000001"))
                .extracting(Trace::eventType)
                .containsSubsequence(
                        "ROOM_READY", "FRONT_STARTED", "CHECK_IN", "CHECK_OUT", "CLEANING_DONE");
        assertThat(bookings.get(s, "R000002").status()).isEqualTo(Status.CANCELLED);
        assertThat(bookings.balance(s, "R000002")).isZero();
        assertThat(ops.trace(s, "R000002"))
                .extracting(Trace::eventType)
                .containsOnlyOnce("FRONT_STARTED", "CANCELLED", "REFUND")
                .doesNotContain("NO_SHOW");
        assertThat(ops.next(s)).isNull();
    }

    @Test
    @Timeout(20)
    void jumpLockDoesNotBlockReadsHeartbeatsOrAnotherHotel() throws Exception {
        var a = fixture(97, 1);
        var b = fixture(98, 1);
        var expired = fixture(99, 1);
        sql.update("UPDATE hotel.sandbox SET expires_at=now() WHERE sandbox_id=?", id(expired));
        // Hold the same row as an advance until every HTTP read has returned. Clients must
        // see the last committed clock, never this uncommitted target or a false 401.
        try (var connection = sql.getDataSource().getConnection();
                var change =
                        connection.prepareStatement(
                                "UPDATE hotel.sandbox SET virtual_now=virtual_now+interval '7 days'"
                                        + " WHERE sandbox_id=?")) {
            connection.setAutoCommit(false);
            change.setString(1, id(a));
            assertThat(change.executeUpdate()).isEqualTo(1);
            try (var feed = open(stream(a))) {
                assertThat(nextFrame(feed).name()).isEqualTo("clock");
                var calls = new ArrayList<CompletableFuture<HttpResponse<String>>>();
                for (int i = 0; i < 8; i++) {
                    calls.add(
                            client.sendAsync(
                                    request(i == 7 ? b : a, "sandboxes/current").GET().build(),
                                    HttpResponse.BodyHandlers.ofString()));
                }
                CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new))
                        .get(5, TimeUnit.SECONDS);
                for (int i = 0; i < calls.size(); i++) {
                    var response = calls.get(i).join();
                    assertThat(response.statusCode()).isEqualTo(200);
                    var state = json.readTree(response.body());
                    assertThat(state.path("sandboxId").asText()).isEqualTo(id(i == 7 ? b : a));
                    assertThat(LocalDateTime.parse(state.path("virtualNow").asText()))
                            .isEqualTo(a.sandbox().virtualNow());
                }
                assertThat(
                                client.send(
                                                request(expired, "sandboxes/current").GET().build(),
                                                HttpResponse.BodyHandlers.discarding())
                                        .statusCode())
                        .isEqualTo(401);
                // A skipped keepAlive must not close the stream on the first heartbeat.
                assertThat(feed.lines().filter(line -> line.contains("heartbeat")).limit(2).count())
                        .isEqualTo(2);
                connection.rollback();
                post(a, "simulation/advance", Map.of("minutes", 60));
                Frame updated;
                do {
                    updated = nextFrame(feed);
                } while (!updated.name().equals("clock"));
                assertThat(LocalDateTime.parse(updated.data().get("virtualNow").asText()))
                        .isEqualTo(a.sandbox().virtualNow().plusHours(1));
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    @Timeout(30)
    void recentStreamStartsWithLastSixtyAndRespectsResumeCursor() throws Exception {
        var a = fixture(100, 1);
        post(a, "simulation/advance", Map.of("minutes", 1440));
        long end = boxes.eventRevision(id(a));
        assertThat(end).isGreaterThan(60);
        String path = "sandboxes/current/events/stream?recent=true";
        String cursor;
        try (var feed = open(request(a, path).GET())) {
            assertThat(nextFrame(feed).name()).isEqualTo("clock");
            var first = nextFrame(feed);
            assertThat(first.data().get("seq").asLong()).isEqualTo(end - 59);
            cursor = first.id();
        }
        post(a, "simulation/advance", Map.of("minutes", 1440));
        try (var feed = open(request(a, path).header("Last-Event-ID", cursor).GET())) {
            assertThat(nextFrame(feed).name()).isEqualTo("clock");
            assertThat(nextFrame(feed).data().get("seq").asLong()).isEqualTo(end - 58);
        }
    }

    BufferedReader open(HttpRequest.Builder stream) throws Exception {
        var res = client.send(stream.build(), HttpResponse.BodyHandlers.ofInputStream());
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("Content-Type"))
                .get()
                .asString()
                .startsWith("text/event-stream");
        return new BufferedReader(new InputStreamReader(res.body(), StandardCharsets.UTF_8));
    }

    record Frame(String id, String name, JsonNode data) {}

    Frame nextFrame(BufferedReader in) throws Exception {
        String id = null, name = null;
        for (String line; (line = in.readLine()) != null; ) {
            if (line.startsWith("id:")) id = line.substring(3);
            if (line.startsWith("event:")) name = line.substring(6);
            if (line.startsWith("data:"))
                return new Frame(id, name, json.readTree(line.substring(5)));
        }
        throw new EOFException("missing server event");
    }

    @Test
    @Timeout(20)
    void sseReplaysCommittedEventsWithoutGapsOrCrossSessionCursors() throws Exception {
        var a = fixture(202L, 1);
        var b = fixture(203L, 1);
        var privateInput =
                new Request(
                        "STD-D", day, day.plusDays(1), 1, 101, null, "hidden-note", "hidden-name");
        String cursor;
        long seq;
        try (var feed = open(stream(a))) {
            Frame clock = nextFrame(feed);
            assertThat(clock.name()).isEqualTo("clock");
            assertThat(clock.data().path("actorType").asText()).isEqualTo("SYSTEM");
            post(b, "operations/rooms/102/facility?broken=true", null);
            var no = post(a, "walk-ins", privateInput).get("reservationNo").asText();
            var first = nextFrame(feed);
            assertThat(first.name()).isEqualTo("domain");
            assertThat(first.data().get("actorType").asText()).isEqualTo("USER");
            assertThat(first.data().toString()).doesNotContain("hidden-");
            cursor = first.id();
            seq = first.data().get("seq").asLong();
            assertThat(cursor).endsWith("-" + seq);
            post(a, "reservations/" + no + "/check-out", null);
        }
        post(a, "operations/rooms/101/facility?broken=true", null);
        post(a, "simulation/advance", Map.of("minutes", 60));
        var expected = ops.events(id(a), seq);
        assertThat(expected)
                .extracting(Trace::eventType)
                .contains(
                        "CHECK_OUT",
                        "FACILITY_FAILURE",
                        "CLEANING_QUEUED",
                        "CLEANING_STARTED",
                        "CLEANING_DONE");
        try (var feed = open(stream(a).header("Last-Event-ID", cursor))) {
            assertThat(nextFrame(feed).name()).isEqualTo("clock");
            for (Trace trace : expected) {
                var event = nextFrame(feed);
                assertThat(event.name()).isEqualTo("domain");
                assertThat(event.data().toString()).doesNotContain("hidden-");
                assertThat(event.data().get("seq").asLong()).isEqualTo(trace.seq());
                assertThat(event.data().get("actorType").asText())
                        .isEqualTo(trace.actorType().name());
                assertThat(event.data().get("eventType").asText()).isEqualTo(trace.eventType());
            }
            post(a, "simulation/reset", null);
            assertThat(feed.lines().toList()).noneMatch(l -> l.startsWith("data:"));
        }
        var crossed =
                client.send(
                        stream(b).header("Last-Event-ID", cursor).build(),
                        HttpResponse.BodyHandlers.ofString());
        assertThat(crossed.statusCode()).isEqualTo(400);
        assertThat(crossed.body()).contains("INVALID_CURSOR");
    }

    @Test
    @Timeout(20)
    void sseLimitsIpAcrossSessionsBeatsAndReleasesIdleSlots() throws Exception {
        var a = fixture(202L, 1);
        var b = fixture(203L, 1);
        try (var feed = open(stream(a));
                var other = open(stream(b))) {
            assertThat(nextFrame(feed).name()).isEqualTo("clock");
            assertThat(nextFrame(other).name()).isEqualTo("clock");
            var blocked =
                    client.send(
                            stream(a).header("X-Forwarded-For", "192.0.2.15").build(),
                            HttpResponse.BodyHandlers.ofString());
            assertThat(blocked.statusCode()).isEqualTo(429);
            assertThat(blocked.body()).contains("STREAM_LIMIT");
            assertThat(feed.lines().toList()).contains(":heartbeat");
            assertThat(other.lines().toList()).contains(":heartbeat");
        }
        try (var reopened = open(stream(a))) {
            assertThat(nextFrame(reopened).name()).isEqualTo("clock");
            post(a, "simulation/play", null);
            var first = nextFrame(reopened);
            if (first.name().equals("domain")) first = nextFrame(reopened);
            assertThat(first.data().get("simState").asText()).isEqualTo("RUNNING");
            Frame next;
            do {
                next = nextFrame(reopened);
            } while (!next.name().equals("clock"));
            assertThat(LocalDateTime.parse(next.data().get("virtualNow").asText()))
                    .isAfter(a.sandbox().virtualNow());
        }
    }

    @Test
    @Timeout(30)
    void ssePagesTheCompleteBottleneckTimelineIncludingFourActors() throws Exception {
        var session = fixture(1234, 1);
        post(session, "simulation/presets/cleaning-bottleneck", null);
        post(session, "simulation/advance", Map.of("minutes", 3000));
        String s = id(session);
        long count =
                sql.queryForObject(
                        "SELECT next_event FROM hotel.sandbox WHERE sandbox_id=?", Long.class, s);
        assertThat(count).isGreaterThan(200);
        var actors = new HashSet<String>();
        var events = new HashSet<String>();
        try (var feed = open(stream(session))) {
            assertThat(nextFrame(feed).name()).isEqualTo("clock");
            for (long seq = 1; seq <= count; seq++) {
                Frame next = nextFrame(feed);
                assertThat(next.data().get("seq").asLong()).isEqualTo(seq);
                actors.add(next.data().get("actorType").asText());
                events.add(next.data().get("eventType").asText());
            }
        }
        assertThat(actors)
                .containsExactlyInAnyOrder("USER", "VIRTUAL_GUEST", "VIRTUAL_STAFF", "SYSTEM");
        assertThat(events)
                .contains(
                        "READY_DELAYED",
                        "CLEANING_DELAYED",
                        "OVERDUE",
                        "ROOM_READY",
                        "CHECK_IN",
                        "ARRIVED");
    }

    @Test
    void liveLastRoomGoesToTheFirstArrivalAndTheOtherSideCannotDoubleCharge() throws Exception {
        // This seed and demand key sample a walk-in. Leave exactly one room open and
        // isolate the two inputs from unrelated Poisson arrivals during the race.
        for (boolean virtualFirst : List.of(true, false)) {
            Session a =
                    tx.execute(
                            status -> {
                                Session session = sessions.create(new CreateSandbox(null, 3L));
                                String s = id(session);
                                sql.update(
                                        "UPDATE hotel.room_runtime_state SET sale_status='STOPPED'"
                                                + " WHERE sandbox_id=? AND room_no<>101",
                                        s);
                                timers.start(s);
                                ops.plan(
                                        s,
                                        session.sandbox()
                                                .virtualNow()
                                                .plusMinutes(virtualFirst ? 0 : 20),
                                        30,
                                        "walk-in",
                                        "DEMAND",
                                        null,
                                        null);
                                return session;
                            });
            var s = id(a);
            var result = send(a, "walk-ins", room("STD-D", 101, 0, 1));
            assertThat(result.statusCode()).isEqualTo(virtualFirst ? 409 : 200);
            await().atMost(Duration.ofSeconds(7))
                    .until(() -> ops.next(s).isAfter(a.sandbox().virtualNow().plusHours(1)));
            var owner = virtualFirst ? Actor.VIRTUAL_GUEST : Actor.USER;
            assertThat(bookings.all(s))
                    .singleElement()
                    .satisfies(
                            r -> {
                                assertThat(r.actorType()).isEqualTo(owner);
                                assertThat(r.status()).isEqualTo(Status.CHECKED_IN);
                                assertThat(r.roomNo()).isEqualTo(101);
                            });
            assertThat(bookings.ledger(s)).hasSize(1);
            assertThat(ops.events(s, 0))
                    .filteredOn(e -> e.result().equals("REJECTED"))
                    .singleElement()
                    .satisfies(rejected -> assertThat(rejected.actorType()).isNotEqualTo(owner));
            var now = boxes.get(s).virtualNow();
            await().atMost(Duration.ofSeconds(4))
                    .until(() -> boxes.get(s).virtualNow().isAfter(now));
        }
    }

    @Test
    void oneHousekeeperFinishesExtraBedBeforeTakingTheNextJob() throws Exception {
        Session a = fixture(247L, 1);
        String s = id(a);
        sql.update("DELETE FROM hotel.virtual_staff WHERE sandbox_id=? AND staff_id=2", s);
        var bed = new Request("DLX-D", day, day.plusDays(1), 3, 301, null, null, null);
        var first = post(a, "walk-ins", bed).get("reservationNo").asText();
        var second = post(a, "walk-ins", room("STD-D", 101, 0, 1)).get("reservationNo").asText();
        post(a, "reservations/" + first + "/check-out", null);
        post(a, "reservations/" + second + "/check-out", null);
        post(a, "simulation/advance", Map.of("minutes", 35));
        assertThat(ops.tasks(s))
                .filteredOn(t -> t.status().equals("IN_PROGRESS"))
                .singleElement()
                .satisfies(
                        t -> {
                            assertThat(t.staffId()).isOne();
                            assertThat(t.minutes()).isEqualTo(35);
                            assertThat(t.roomNo()).isEqualTo(301);
                        });
        assertThat(ops.tasks(s))
                .anyMatch(
                        t ->
                                t.roomNo() == 101
                                        && t.status().equals("WAITING")
                                        && t.staffId() == null);
        post(a, "simulation/advance", Map.of("minutes", 1));
        assertThat(ops.tasks(s))
                .singleElement()
                .satisfies(
                        t -> {
                            assertThat(t.staffId()).isOne();
                            assertThat(t.roomNo()).isEqualTo(101);
                            assertThat(t.expectedStart()).isEqualTo(day.atTime(15, 36));
                        });
        assertThat(ops.events(s, 0))
                .filteredOn(t -> t.virtualAt().equals(day.atTime(15, 36)))
                .extracting(Trace::eventType)
                .containsSubsequence("CLEANING_DONE", "CLEANING_STARTED");
    }

    @Test
    void arrivedCustomerGetsPriorityOverAnEmptyRoomWaitingForCleaning() throws Exception {
        var session = fixture(247L, 1);
        var s = id(session);
        sql.update("DELETE FROM hotel.virtual_staff WHERE sandbox_id=? AND staff_id=2", s);
        for (int number : List.of(101, 102)) {
            var no =
                    post(session, "walk-ins", room("STD-D", number, 0, 1))
                            .get("reservationNo")
                            .asText();
            post(session, "reservations/" + no + "/check-out", null);
        }
        var next =
                post(session, "reservations", room("STD-D", 102, 0, 1))
                        .get("reservationNo")
                        .asText();
        assertThat(send(session, "reservations/" + next + "/check-in", null).statusCode())
                .isEqualTo(409);
        post(session, "simulation/advance", Map.of("minutes", 1));
        assertThat(ops.tasks(s))
                .filteredOn(t -> t.status().equals("IN_PROGRESS"))
                .extracting(Task::roomNo)
                .containsExactly(102);
    }

    @Test
    void eachAutomaticSpeedMultipliesOnlyTheElapsedWallInterval() throws Exception {
        record Reading(Instant anchor, LocalDateTime now) {}
        var session = fixture(71L, 1);
        String s = id(session);
        java.util.function.Supplier<Reading> reading =
                () ->
                        tx.execute(
                                status -> {
                                    var box = boxes.lock(s);
                                    return new Reading(timers.window(s).anchor(), box.virtualNow());
                                });
        post(session, "simulation/play", null);
        for (double speed : List.of(0.5, 1.0, 2.0, 3.0)) {
            post(session, "simulation/speed", Map.of("speed", speed));
            var first = reading.get();
            await().atMost(Duration.ofSeconds(6))
                    .until(() -> boxes.get(s).virtualNow().isAfter(first.now()));
            var last = reading.get();
            var elapsed = Duration.between(first.anchor(), last.anchor());
            assertThat(Duration.between(first.now(), last.now()))
                    .isEqualTo(elapsed.multipliedBy((long) (1200 * speed)));
        }
    }
}
