package com.hotelflow;

import static com.hotelflow.Hotel.*;
import static com.hotelflow.Hotel.Actor.*;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

@SpringBootTest(
        properties = {
            "hotel.sandbox.max-active=3",
            "GEMINI_PAID_API_KEY=",
            "GEMINI_FREE_API_KEY=",
            "OPS_ADMIN_KEY=",
            "hotel.simulation.auto=false",
            "hotel.simulation.guests=false",
            "hotel.seed-groups=0",
            "hotel.initial-time=2026-06-18T15:00:00"
        })
@AutoConfigureMockMvc
@Testcontainers
@DirtiesContext
class HotelIntegrationTests {
    @Container
    static final PostgreSQLContainer<?> db =
            new PostgreSQLContainer<>("postgres:17-alpine")
                    .withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", db::getJdbcUrl);
        registry.add("spring.datasource.username", db::getUsername);
        registry.add("spring.datasource.password", db::getPassword);
    }

    @Autowired SandboxService sessions;
    @Autowired SandboxMapper boxes;
    @Autowired DashboardMapper stats;
    @Autowired AiMapper ai;
    @Autowired BookingService service;
    @Autowired BookingMapper bookings;
    @Autowired OperationsMapper ops;
    @Autowired InventoryMapper rooms;
    @Autowired HotelClock clock;
    @Autowired Pricing pricing;
    @Autowired CommandBus bus;
    @Autowired History history;
    @Autowired JdbcTemplate sql;
    @Autowired MockMvc mvc;
    Session session;
    String s;
    final LocalDate today = LocalDate.of(2026, 6, 18);

    @BeforeEach
    void prepare() {
        session = sessions.create(new CreateSandbox(null, 1L));
        s = session.sandbox().sandboxId();
    }

    Request request(String product, int room, int offset, int nights, int guests) {
        return new Request(
                product,
                today.plusDays(offset),
                today.plusDays(offset + nights),
                guests,
                room == 0 ? null : room,
                "STANDARD",
                null,
                null);
    }

    Reservation reserve(Actor actor, String key, Request input, boolean walk) {
        return bus.execute(
                s,
                actor,
                key,
                walk ? "WALK_IN" : "BOOK",
                null,
                input,
                Reservation.class,
                c -> service.book(c, input, walk, null));
    }

    Reservation book(String key, Request input) {
        return reserve(USER, key, input, false);
    }

    Reservation apply(
            Reservation r, String key, BiFunction<Context, Reservation, Reservation> action) {
        return bus.execute(
                s,
                r.actorType(),
                key,
                key,
                r.reservationNo(),
                null,
                Reservation.class,
                c -> action.apply(c, bookings.get(s, r.reservationNo())));
    }

    Reservation enter(Reservation r) {
        return apply(r, "enter" + r.reservationNo(), (c, b) -> service.enter(c, b, false, false));
    }

    Reservation cancel(Reservation r) {
        return apply(r, "cancel" + r.reservationNo(), (c, b) -> service.cancel(c, b, false));
    }

    void advance(long minutes) {
        bus.execute(
                s,
                SYSTEM,
                UUID.randomUUID().toString(),
                "ADVANCE",
                null,
                minutes,
                Sandbox.class,
                c -> clock.advance(c, minutes));
    }

    @Test
    void seasonalWeekendExtraBedAndCapacity() {
        LocalDate july = LocalDate.of(2026, 7, 3);
        Request input = new Request("DLX-D", july, july.plusDays(3), 3, null, null, "  ", null);
        Reservation r = book("price", input);
        assertThat(r.extraBedApplied()).isTrue();
        assertThat(r.cleaningMinutes()).isEqualTo(35);
        assertThat(r.roomTotal()).isEqualTo(264000 * 2 + 225000);
        assertThat(r.specialRequest()).isNull();
        assertThat(history.latest(r).nights())
                .extracting(Night::weekendCharge)
                .containsExactly(30000, 30000, 0);
        assertThat(pricing.search(boxes.get(s), july, july.plusDays(3), 4)).hasSize(2);
        assertThatThrownBy(() -> book("capacity", request("DLX-D", 0, 0, 1, 4)))
                .hasMessage("CAPACITY_EXCEEDED");
    }

    private void race(Actor a, Actor b, int room) throws Exception {
        Request input = request("STE-F", room, 0, 1, 3);
        CyclicBarrier start = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            List<Future<String>> outcomes = new ArrayList<>();
            for (Actor actor : List.of(a, b)) {
                outcomes.add(
                        executor.submit(
                                () -> {
                                    String key = UUID.randomUUID().toString();
                                    start.await(5, TimeUnit.SECONDS);
                                    try {
                                        reserve(actor, key, input, false);
                                        return "OK";
                                    } catch (Problem failure) {
                                        assertThat(failure.status).isEqualTo(409);
                                        return failure.getMessage();
                                    }
                                }));
            }
            assertThat(
                            List.of(
                                    outcomes.get(0).get(10, TimeUnit.SECONDS),
                                    outcomes.get(1).get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("OK", "NO_ROOM_AVAILABLE");
        }
        assertThat(rooms.calendar(s)).hasSize(1);
        assertThat(bookings.ledger(s)).hasSize(1);
        assertThat(bookings.all(s)).hasSize(1);
        assertThat(ops.events(s, 0)).filteredOn(e -> e.result().equals("REJECTED")).hasSize(1);
        advance(1200);
        assertThat(bookings.all(s).getFirst().status()).isEqualTo(Status.NO_SHOW);
    }

    @Test
    void lastAvailableProductAllowsOneWinner() throws Exception {
        race(USER, USER, 0);
    }

    @Test
    void userAndVirtualGuestContendForSameRoom() throws Exception {
        race(USER, VIRTUAL_GUEST, 701);
    }

    @Test
    void neitherActorHasPriorityOrValidationExemptions() {
        Request one = request("STE-F", 701, 0, 1, 4);
        Reservation winner = reserve(VIRTUAL_GUEST, "virtual", one, false);
        assertThatThrownBy(() -> book("second", one)).hasMessage("NO_ROOM_AVAILABLE");
        cancel(winner);
        book("user", one);
        assertThatThrownBy(() -> reserve(VIRTUAL_GUEST, "third", one, false))
                .hasMessage("NO_ROOM_AVAILABLE");
        for (Actor actor : List.of(USER, VIRTUAL_GUEST)) {
            assertThatThrownBy(
                            () ->
                                    reserve(
                                            actor,
                                            actor.name(),
                                            request("STE-F", 701, 0, 1, 5),
                                            false))
                    .hasMessage("CAPACITY_EXCEEDED");
        }
        assertThat(ops.events(s, 0)).extracting(Trace::actorType).contains(USER, VIRTUAL_GUEST);
    }

    @Test
    void postgresExcludesOverlappingRoomPeriodsEvenOnDirectInsert() {
        Reservation r = book("first", request("STD-D", 101, 0, 2, 2));
        Reservation other = book("second", request("STD-D", 102, 0, 1, 2));
        rooms.release(s, other.reservationNo());
        assertThatThrownBy(
                        () ->
                                rooms.assign(
                                        s,
                                        other.reservationNo(),
                                        101,
                                        today.atTime(16, 0),
                                        r.dueAt()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("exclusion");
        assertThat(rooms.calendar(s)).hasSize(1);
    }

    @Test
    void dirtyAndCleaningBlockCheckInUntilWorkerFinishes() {
        Reservation first = enter(book("first", request("DLX-D", 301, 0, 1, 3)));
        apply(first, "depart", service::checkout);
        Reservation second = book("second", request("DLX-D", 301, 0, 1, 2));
        assertThat(ops.tasks(s).getFirst().minutes()).isEqualTo(35);
        assertThatThrownBy(() -> enter(second)).hasMessage("ROOM_NOT_READY");
        advance(1);
        assertThat(ops.tasks(s).getFirst().status()).isEqualTo("IN_PROGRESS");
        assertThatThrownBy(() -> enter(second)).hasMessage("ROOM_NOT_READY");
        advance(35);
        assertThat(ops.tasks(s)).isEmpty();
        assertThat(enter(second).status()).isEqualTo(Status.CHECKED_IN);
        assertThat(ops.trace(s, first.reservationNo()))
                .extracting(Trace::actorType)
                .contains(USER, SYSTEM, VIRTUAL_STAFF);
    }

    @Test
    void cancellationRestoresCapacityAndNeverChargesOrRefundsTwice() {
        Request input = request("STE-F", 701, 0, 2, 3);
        Reservation r = book("pay", input);
        assertThat(book("pay", input)).isEqualTo(r);
        assertThatThrownBy(() -> book("pay", request("STE-F", 701, 0, 3, 3)))
                .hasMessage("KEY_REUSED");
        assertThat(pricing.search(boxes.get(s), today, today.plusDays(2), 3))
                .filteredOn(o -> o.product().code().equals("STE-F"))
                .extracting(Offer::available)
                .containsExactly(0L);
        assertThat(cancel(r).status()).isEqualTo(Status.CANCELLED);
        cancel(r);
        assertThatThrownBy(() -> apply(r, "another", (c, b) -> service.cancel(c, b, false)))
                .hasMessage("NOT_CONFIRMED");
        assertThat(rooms.calendar(s)).isEmpty();
        assertThat(ops.next(s)).isNull();
        assertThat(bookings.ledger(s))
                .extracting(Payment::amount)
                .containsExactly(704000L, 544000L);
        assertThat(bookings.metrics(s).revenue()).isZero();
        assertThat(stats.daily(s, today, today).getFirst().feeRevenue()).isEqualTo(160000);
        assertThat(bookings.metrics(s).cancellationRate()).isEqualTo(1.0);
        assertThat(book("again", input).roomNo()).isEqualTo(701);
    }

    @Test
    void freeAndNonRefundablePolicyUseSnapshots() {
        Reservation free = book("free", request("STD-T", 201, 2, 1, 1));
        cancel(free);
        assertThat(bookings.balance(s, free.reservationNo())).isZero();
        Request strict =
                new Request(
                        "STD-T",
                        today.plusDays(2),
                        today.plusDays(3),
                        1,
                        201,
                        "NON_REFUNDABLE",
                        null,
                        null);
        Reservation locked = book("locked", strict);
        cancel(locked);
        assertThat(bookings.balance(s, locked.reservationNo())).isEqualTo(locked.roomTotal());
    }

    @Test
    void walkInCannotTakeFutureAllocation() {
        book("future", request("STE-F", 701, 1, 1, 2));
        assertThatThrownBy(() -> reserve(USER, "walk", request("STE-F", 701, 0, 2, 2), true))
                .hasMessage("NO_ROOM_AVAILABLE");
        Reservation walk = reserve(USER, "walk2", request("STE-F", 701, 0, 1, 2), true);
        assertThat(walk.status()).isEqualTo(Status.CHECKED_IN);
        assertThat(bookings.ledger(s)).hasSize(2);
    }

    @Test
    void unauthorizedDelayKeepsOccupancyAndDefersCleaning() {
        Reservation first = enter(book("old", request("STD-D", 101, 0, 1, 1)));
        Reservation next = book("next", request("STD-D", 101, 1, 2, 2));
        advance(24 * 60);
        assertThat(bookings.get(s, first.reservationNo()).overdue()).isTrue();
        assertThat(bookings.get(s, next.reservationNo()).readyDelayed()).isTrue();
        assertThat(bookings.metrics(s).occupied()).isOne();
        assertThat(bookings.balance(s, first.reservationNo())).isEqualTo(first.bill() + 30000);
        assertThat(ops.tasks(s)).isEmpty();
        assertThatThrownBy(() -> enter(next)).hasMessage("ROOM_NOT_READY");
        apply(first, "out", service::checkout);
        assertThat(ops.tasks(s).getFirst().queuedAt()).isEqualTo(today.plusDays(1).atTime(15, 0));
        advance(26);
        assertThat(enter(next).roomNo()).isEqualTo(101);
    }

    @Test
    void extensionFailsAtomicallyThenMoveAndExtendSettlesDifference() {
        Reservation first = enter(book("old", request("STD-D", 101, 0, 1, 2)));
        book("next", request("STD-D", 101, 1, 1, 2));
        LocalDate end = today.plusDays(2);
        assertThatThrownBy(
                        () ->
                                apply(
                                        first,
                                        "long",
                                        (c, b) ->
                                                service.moveOrExtend(
                                                        c, b, new Move("STD-D", 101, end), true)))
                .hasMessage("EXTENSION_CONFLICT");
        assertThat(bookings.get(s, first.reservationNo())).isEqualTo(first);
        Reservation moved =
                apply(
                        first,
                        "move",
                        (c, b) -> service.moveOrExtend(c, b, new Move("DLX-D", 301, end), false));
        assertThat(moved.roomNo()).isEqualTo(301);
        assertThat(moved.bill()).isEqualTo(330000);
        assertThat(bookings.balance(s, moved.reservationNo())).isEqualTo(moved.bill());
        assertThat(ops.tasks(s)).extracting(Task::roomNo).containsExactly(101);
        Reservation cheaper =
                apply(
                        moved,
                        "down",
                        (c, b) -> service.moveOrExtend(c, b, new Move("STD-T", 201, end), false));
        assertThat(bookings.balance(s, cheaper.reservationNo())).isEqualTo(242000);
        assertThat(bookings.ledger(s)).extracting(Payment::kind).contains("REFUND");
    }

    @Test
    void guaranteeIsExclusiveAtElevenAndRecoveryUsesANewAssignment() {
        Reservation arrived = book("before", request("STD-D", 101, 0, 2, 1));
        Reservation absent = book("miss", request("STD-T", 201, 0, 2, 1));
        advance(1199);
        assertThat(bookings.metrics(s).revenue()).isZero();
        assertThat(enter(arrived).status()).isEqualTo(Status.CHECKED_IN);
        assertThat(bookings.get(s, absent.reservationNo()).status()).isEqualTo(Status.CONFIRMED);
        advance(1);
        assertThat(bookings.get(s, absent.reservationNo()).status()).isEqualTo(Status.NO_SHOW);
        assertThatThrownBy(() -> enter(absent)).hasMessage("NOT_CONFIRMED");
        assertThat(bookings.balance(s, absent.reservationNo())).isEqualTo(110000);
        var closed = stats.daily(s, today, today.plusDays(1));
        assertThat(closed.getFirst().revenue()).isEqualTo(100000);
        assertThat(closed.getLast().revenue()).isZero();
        assertThat(closed.getLast().feeRevenue()).isEqualTo(110000);
        assertThat(bookings.ledger(s))
                .filteredOn(p -> p.kind().equals("REFUND"))
                .extracting(Payment::amount)
                .containsExactly(132000L);
        Reservation replacement =
                apply(
                        absent,
                        "recover",
                        (c, b) -> service.recover(c, b, request("DLX-D", 301, 1, 1, 2)));
        assertThat(replacement.recoveredFrom()).isEqualTo(absent.reservationNo());
        assertThat(replacement.status()).isEqualTo(Status.CHECKED_IN);
        assertThatThrownBy(
                        () ->
                                apply(
                                        absent,
                                        "again",
                                        (c, b) ->
                                                service.recover(
                                                        c, b, request("DLX-D", 302, 1, 1, 2))))
                .hasMessage("NOT_RECOVERABLE");
    }

    @Test
    void bearerScopeAndTtlAreEnforcedAtTheApiAndDatabase() throws Exception {
        Session other = sessions.create(new CreateSandbox("다른 호텔", 2L));
        Reservation r = book("a", request("STE-F", 701, 0, 2, 1));
        String path = "/api/reservations/" + r.reservationNo();
        String a = "Bearer " + session.token(), b = "Bearer " + other.token();
        mvc.perform(get(path)).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", a)).andExpect(status().isOk());
        mvc.perform(get(path + "/trace").header("Authorization", b))
                .andExpect(status().isNotFound());
        mvc.perform(
                        post(path + "/cancel")
                                .header("Authorization", b)
                                .header("Idempotency-Key", "b"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/operations/metrics").header("Authorization", b))
                .andExpect(jsonPath("$.revenue").value(0));
        mvc.perform(
                        post("/api/sandboxes")
                                .contentType("application/json")
                                .content("{\"sandboxId\":\"other\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(
                        patch("/api/sandboxes/current")
                                .header("Authorization", b)
                                .contentType("application/json")
                                .content("{\"hotelName\":\"  두 번째  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hotelName").value("두 번째"));
        assertThat(boxes.get(s).hotelName()).isEqualTo("호텔 플로우 서울");
        String original = s;
        s = other.sandbox().sandboxId();
        book("a", request("STE-F", 701, 0, 2, 1));
        advance(60 * 24 * 3);
        assertThat(boxes.get(original)).isNotNull();
        sql.update(
                "UPDATE hotel.sandbox SET expires_at=now()-interval '1 second' WHERE sandbox_id=?",
                s);
        mvc.perform(get("/api/sandboxes/current").header("Authorization", b))
                .andExpect(status().isUnauthorized());
        sessions.purge();
        assertThat(bookings.all(s)).isEmpty();
        assertThat(ops.events(s, 0)).isEmpty();
        assertThat(rooms.calendar(s)).isEmpty();
        assertThat(bookings.get(original, r.reservationNo())).isEqualTo(r);
    }

    @Test
    void earlyAndLateCheckInFeesAndExtension() {
        Reservation r = book("day", request("STD-D", 101, 1, 1, 2));
        assertThatThrownBy(() -> enter(r)).hasMessage("INVALID_CHECK_IN_TIME");
        advance(18 * 60);
        Reservation early = apply(r, "early", (c, b) -> service.enter(c, b, true, false));
        assertThat(early.fees()).isEqualTo(30000);
        Reservation extended =
                apply(
                        early,
                        "extend",
                        (c, b) ->
                                service.moveOrExtend(
                                        c, b, new Move("STD-D", 101, today.plusDays(3)), true));
        assertThat(extended.roomTotal()).isEqualTo(240000);
        Reservation late = apply(extended, "late", (c, b) -> service.late(c, b, 14));
        assertThat(late.fees()).isEqualTo(60000);
        assertThat(late.dueAt()).isEqualTo(today.plusDays(3).atTime(14, 0));
        assertThat(bookings.balance(s, r.reservationNo())).isEqualTo(300000);
        assertThat(rooms.calendar(s).getFirst().endsAt()).isEqualTo(late.dueAt().plusMinutes(25));
        advance(2 * 1440);
        var days = stats.daily(s, today, today.plusDays(3));
        assertThat(days).extracting(Dashboard.PeriodStats::revenue).containsExactly(0L,120000L,120000L,0L);
        assertThat(days.get(1).feeRevenue()).isEqualTo(60000);
    }

    @Test
    void changedPeriodReleasesOldRoomReplacesDeadlineAndPreservesSnapshot() {
        Reservation original = book("first", request("STD-D", 101, 1, 1, 2));
        Request changed =
                new Request(
                        "DLX-D", today.plusDays(3), today.plusDays(4), 3, 301, null, "합성메모", null);
        Reservation after = apply(original, "edit", (c, b) -> service.change(c, b, changed));
        assertThat(after.specialRequest()).isEqualTo("합성메모");
        assertThat(after.priceSnapshot().size()).isEqualTo(2);
        assertThat(ops.next(s)).isEqualTo(today.plusDays(4).atTime(11, 0));
        assertThat(bookings.balance(s, after.reservationNo())).isEqualTo(180000);
        assertThat(ops.trace(s, original.reservationNo()).toString()).doesNotContain("합성메모");
        book("reused", request("STD-D", 101, 1, 1, 2));
        advance(48 * 60);
        assertThat(bookings.get(s, after.reservationNo()).status()).isEqualTo(Status.CONFIRMED);
    }

    @Test
    void brokenRoomStopsSalesAndNotifiesExistingReservation() {
        Reservation r = book("first", request("STE-F", 701, 0, 1, 2));
        Room broken =
                bus.execute(
                        s,
                        SYSTEM,
                        "failure",
                        "FACILITY",
                        null,
                        701,
                        Room.class,
                        c -> clock.facility(c, 701, true));
        assertThat(broken.facilityStatus()).isEqualTo("OUT_OF_ORDER");
        assertThat(broken.saleStatus()).isEqualTo("STOPPED");
        assertThat(ops.trace(s, r.reservationNo()))
                .extracting(Trace::eventType)
                .contains("ALTERNATIVE_ROOM_REVIEW");
        assertThatThrownBy(() -> enter(r)).hasMessage("ROOM_NOT_READY");
        assertThatThrownBy(() -> book("later", request("STE-F", 0, 3, 1, 2)))
                .hasMessage("NO_ROOM_AVAILABLE");
    }

    @Test
    void sameSeedBuildsConsistentInitialHistory() {
        SeedDataGenerator generator =
                new SeedDataGenerator(service, bookings, clock, boxes, rooms, history, 2);
        SandboxService seeded =
                new SandboxService(
                        boxes,
                        generator,
                        new SandboxPolicy(Duration.ofDays(14), 100),
                        2,
                        "2026-06-18T15:00:00");
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(
                        Objects.requireNonNull(transactionManager));
        String a =
                tx.execute(t -> seeded.create(new CreateSandbox(null, 42L)).sandbox().sandboxId());
        String b =
                tx.execute(t -> seeded.create(new CreateSandbox(null, 42L)).sandbox().sandboxId());
        assertThat(bookings.all(a)).hasSize(14).containsExactlyElementsOf(bookings.all(b));
        assertThat(rooms.calendar(a)).containsExactlyElementsOf(rooms.calendar(b));
        assertThat(bookings.ledger(a)).containsExactlyElementsOf(bookings.ledger(b));
        assertThat(ops.events(a, 0)).containsExactlyElementsOf(ops.events(b, 0));
        assertThat(ops.tasks(a)).hasSize(2).allMatch(t -> t.status().equals("IN_PROGRESS"));
        assertThat(bookings.metrics(a).occupied()).isEqualTo(4);
        for (Reservation r : bookings.all(a)) {
            assertThat(ops.trace(a, r.reservationNo())).isNotEmpty();
            assertThat(bookings.balance(a, r.reservationNo()))
                    .isEqualTo(r.status() == Status.CANCELLED ? 0 : r.bill());
        }
    }

    @Test
    void seededYearIsIsolatedDeterministicAndDoesNotDuplicateTheLedger() {
        var tx =
                new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        var seeded =
                new SandboxService(
                        boxes,
                        new SeedDataGenerator(service, bookings, clock, boxes, rooms, history, 1),
                        new SandboxPolicy(Duration.ofDays(14), 100),
                        2,
                        "2026-06-18T15:00:00");
        var a = tx.execute(t -> seeded.create(new CreateSandbox(null, 42L))).sandbox();
        var b = tx.execute(t -> seeded.create(new CreateSandbox(null, 43L))).sandbox();
        var from = today.minusYears(1);
        var id = a.sandboxId();
        var daily = stats.daily(id, from, today);
        assertThat(stats.coverage(id))
                .isEqualTo(new DashboardMapper.Coverage(from, today.minusDays(3)));
        assertThat(daily).hasSize(366);
        assertThat(daily.subList(0, 362))
                .allMatch(
                        d ->
                                d.historicalDays() == 1
                                        && d.netReceipts() == d.payments() - d.refunds()
                                        && d.soldNights() == d.occupied()
                                        && d.occupied() <= 25
                                        && d.occupied() + d.cancelled() <= d.reservations());
        var archive = daily.subList(0, 362);
        assertThat(archive.stream().mapToLong(d -> d.revenue() + d.feeRevenue()).sum())
                .isEqualTo(archive.stream().mapToLong(Dashboard.PeriodStats::netReceipts).sum());
        sql.update("UPDATE hotel.simulation_daily_history SET room_revenue=NULL,fee_revenue=NULL WHERE sandbox_id=?", id);
        new ArchiveReplay(sql, rooms, history).run(null);
        assertThat(stats.daily(id, from, today)).isEqualTo(daily);
        assertThat(daily.subList(362, 366)).allMatch(d -> d.historicalDays() == 0);
        assertThat(stats.daily(b.sandboxId(), from, today)).isNotEqualTo(daily);
        assertThat(stats.daily(s, from, today))
                .allMatch(d -> d.historicalDays() == 0 && d.revenue() == 0);
        long total = daily.stream().mapToLong(Dashboard.PeriodStats::revenue).sum();
        var monthly = stats.statistics(id, from, today, Dashboard.Granularity.MONTHLY.pattern);
        assertThat(monthly).hasSize(13);
        assertThat(monthly.stream().mapToLong(Dashboard.PeriodStats::revenue).sum())
                .isEqualTo(total);
        assertThat(bookings.metrics(id).revenue()).isEqualTo(total);
        var revenue = ai.revenue(id, a.virtualNow());
        assertThat(revenue.totalNetRevenueKrw()).isEqualTo(total);
        assertThat(revenue.monthNetRevenueKrw()).isEqualTo(monthly.getLast().revenue());
        var reset = tx.execute(t -> seeded.restart(id, true)).sandbox();
        assertThat(stats.daily(reset.sandboxId(), from, today)).isEqualTo(daily);
        assertThat(
                        sql.queryForObject(
                                "select count(*) from hotel.simulation_daily_history where"
                                        + " sandbox_id=?",
                                Integer.class,
                                id))
                .isZero();
    }

    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Test
    void onlyTwoStaffCanCleanConcurrentlyAndAnotherJobWaits() {
        for (int i = 1; i <= 3; i++) {
            Reservation r = enter(book("room" + i, request("STD-D", 100 + i, 0, 1, 1)));
            apply(r, "exit" + i, service::checkout);
        }
        advance(1);
        assertThat(ops.tasks(s)).filteredOn(t -> t.status().equals("IN_PROGRESS")).hasSize(2);
        assertThat(ops.tasks(s)).filteredOn(t -> t.status().equals("WAITING")).hasSize(1);
        advance(25);
        assertThat(ops.tasks(s)).hasSize(1).allMatch(t -> t.status().equals("IN_PROGRESS"));
        advance(25);
        assertThat(ops.tasks(s)).isEmpty();
    }

    @Test
    void pricePenaltyCutoffAndAdvanceAreIdempotent() {
        Reservation r = book("soon", request("STD-D", 101, 1, 2, 1));
        Sandbox advanced =
                bus.execute(
                        s,
                        SYSTEM,
                        "clock",
                        "ADVANCE",
                        null,
                        180,
                        Sandbox.class,
                        c -> clock.advance(c, 180));
        assertThat(
                        bus.execute(
                                s,
                                SYSTEM,
                                "clock",
                                "ADVANCE",
                                null,
                                180,
                                Sandbox.class,
                                c -> clock.advance(c, 180)))
                .isEqualTo(advanced);
        assertThat(advanced.virtualNow()).isEqualTo(today.atTime(18, 0));
        cancel(r);
        assertThat(bookings.balance(s, r.reservationNo())).isEqualTo(60000);
    }

    @Test
    void earlyAfternoonAndLateConflictLeaveExistingHoldUntouched() {
        Reservation r = book("early", request("STD-T", 201, 1, 1, 2));
        advance(21 * 60);
        Reservation early = apply(r, "enter", (c, b) -> service.enter(c, b, true, false));
        assertThat(early.fees()).isEqualTo(15000);
        Reservation next = book("next", request("STD-T", 201, 2, 1, 1));
        // The next stay already holds an approved early arrival slot.
        sql.update(
                "UPDATE hotel.room_assignment SET starts_at=? WHERE sandbox_id=? AND"
                        + " reservation_no=? AND active",
                today.plusDays(2).atTime(14, 15),
                s,
                next.reservationNo());
        List<Assignment> before = rooms.calendar(s);
        assertThatThrownBy(() -> apply(early, "late", (c, b) -> service.late(c, b, 14)))
                .hasMessage("LATE_CONFLICT");
        assertThat(rooms.calendar(s)).isEqualTo(before);
        assertThat(bookings.balance(s, r.reservationNo())).isEqualTo(early.bill());
    }

    @Test
    void previewOnlyReadsAndFailedModificationKeepsOriginal() throws Exception {
        Reservation r = book("first", request("STD-D", 101, 0, 2, 1));
        book("second", request("DLX-D", 301, 0, 1, 2));
        String path = "/api/reservations/" + r.reservationNo();
        mvc.perform(post(path + "/preview").header("Authorization", "Bearer " + session.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.penalty").value(50000))
                .andExpect(jsonPath("$.refund").value(170000));
        assertThatThrownBy(
                        () ->
                                apply(
                                        r,
                                        "edit",
                                        (c, b) ->
                                                service.change(
                                                        c, b, request("DLX-D", 301, 0, 2, 2))))
                .hasMessage("NO_ROOM_AVAILABLE");
        assertThat(bookings.get(s, r.reservationNo())).isEqualTo(r);
        assertThat(bookings.ledger(s)).hasSize(2);
        assertThat(rooms.calendar(s)).hasSize(2);
    }

    @Test
    void httpBookingToCleaningAndTrace() throws Exception {
        String auth = "Bearer " + session.token();
        String body = history.encode(request("STD-D", 101, 0, 1, 2));
        String response =
                mvc.perform(
                                post("/api/reservations")
                                        .header("Authorization", auth)
                                        .header("Idempotency-Key", "confirm")
                                        .contentType("application/json")
                                        .content(body))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("CONFIRMED"))
                        .andExpect(jsonPath("$.priceSnapshot[0].total").value(100000))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        String no = history.decode(response, Reservation.class).reservationNo();
        String path = "/api/reservations/" + no;
        for (String action : List.of("check-in", "check-out")) {
            mvc.perform(
                            post(path + "/" + action)
                                    .header("Authorization", auth)
                                    .header("Idempotency-Key", action))
                    .andExpect(status().isOk());
        }
        mvc.perform(get("/api/operations/cleaning").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].reservationNo").value(no));
        mvc.perform(get(path + "/trace").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[3].afterData.status").value("CHECKED_IN"))
                .andExpect(jsonPath("$[5].eventType").value("CLEANING_QUEUED"));
    }

    @Test
    void databaseGuardsCapacityChargeAndTraceConsistency() {
        Reservation r = book("guard", request("DLX-D", 301, 0, 1, 2));
        Reservation other = book("extra", request("STD-D", 101, 0, 1, 1));
        assertThatThrownBy(
                        () ->
                                sql.update(
                                        "UPDATE hotel.reservation SET guest_count=4 WHERE"
                                                + " sandbox_id=? AND reservation_no=?",
                                        s,
                                        r.reservationNo()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(
                        () ->
                                sql.update(
                                        "UPDATE hotel.reservation SET extra_bed_applied=true WHERE"
                                                + " sandbox_id=? AND reservation_no=?",
                                        s,
                                        r.reservationNo()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(
                        () ->
                                bookings.payment(
                                        new Context(s, today.atTime(15, 0), USER, "another"),
                                        r.reservationNo(),
                                        "second",
                                        "PAYMENT",
                                        100))
                .isInstanceOf(DataIntegrityViolationException.class);
        long seq = ops.trace(s, r.reservationNo()).getFirst().seq();
        assertThatThrownBy(() -> ops.step(s, other.reservationNo(), seq))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void waitingGuestKeepsGuaranteeAndReadinessIsRecheckedAfterRepair() {
        Reservation r = book("guest", request("STD-D", 101, 0, 2, 1));
        bus.execute(
                s,
                SYSTEM,
                "broken",
                "FACILITY",
                null,
                101,
                Room.class,
                c -> clock.facility(c, 101, true));
        assertThatThrownBy(() -> enter(r)).hasMessage("ROOM_NOT_READY");
        advance(1200);
        assertThat(bookings.get(s, r.reservationNo()).status()).isEqualTo(Status.CONFIRMED);
        bus.execute(
                s,
                SYSTEM,
                "restored",
                "FACILITY",
                null,
                101,
                Room.class,
                c -> clock.facility(c, 101, false));
        assertThat(bookings.get(s, r.reservationNo()).readyDelayed()).isFalse();
        assertThat(enter(r).status()).isEqualTo(Status.CHECKED_IN);
    }

    @Test
    void headerRestoresAndSlidesExactlyFourteenRealDays() throws Exception {
        String token = session.token();
        sql.update(
                """
                UPDATE hotel.sandbox
                SET last_active_at = now() - interval '335 hours',
                    expires_at = now() + interval '1 hour'
                WHERE sandbox_id = ?
                """,
                s);
        mvc.perform(get("/api/sandboxes/current").header("X-Sandbox-Token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sandboxId").value(s))
                .andExpect(jsonPath("$.token").doesNotExist());
        assertThat(
                        sql.queryForObject(
                                """
                                SELECT expires_at - last_active_at = interval '336 hours'
                                    AND last_active_at >= now() - interval '1 minute'
                                FROM hotel.sandbox WHERE sandbox_id = ?
                                """,
                                Boolean.class,
                                s))
                .isTrue();
        advance(60 * 24 * 7);
        advance(60 * 24 * 7);
        advance(60 * 24);
        mvc.perform(get("/api/sandboxes/current").header("X-Sandbox-Token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sandboxId").value(s));
    }

    @Test
    void invalidAndExpiredTokensDoNotReviveExpiredData() throws Exception {
        sql.update(
                """
                UPDATE hotel.sandbox SET last_active_at = now() - interval '336 hours',
                    expires_at = now() WHERE sandbox_id = ?
                """,
                s);
        for (String token : List.of("not-an-issued-token", session.token())) {
            mvc.perform(get("/api/sandboxes/current").header("X-Sandbox-Token", token))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("SANDBOX_INVALID_OR_EXPIRED"))
                    .andExpect(jsonPath("$.message").isNotEmpty());
        }
        assertThat(
                        sql.queryForObject(
                                "SELECT expires_at <= now() FROM hotel.sandbox WHERE sandbox_id ="
                                        + " ?",
                                Boolean.class,
                                s))
                .isTrue();
        sessions.purge();
        assertThat(boxes.get(s)).isNull();
    }

    @Test
    void resetRevokesOldTokenCascadesAndKeepsOtherSession() throws Exception {
        Session other = sessions.create(new CreateSandbox("다른 호텔", 2L));
        book("before-reset", request("STD-D", 101, 0, 1, 1));
        var result =
                mvc.perform(
                                post("/api/sandboxes/current/reset")
                                        .header("X-Sandbox-Token", session.token()))
                        .andExpect(status().isOk())
                        .andReturn();
        Session fresh =
                history.decode(
                        result.getResponse()
                                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8),
                        Session.class);
        assertThat(fresh.sandbox().sandboxId()).isNotEqualTo(s);
        assertThat(fresh.token()).isNotEqualTo(session.token());
        assertThat(boxes.get(s)).isNull();
        assertThat(bookings.all(s)).isEmpty();
        assertThat(bookings.ledger(s)).isEmpty();
        assertThat(ops.events(s, 0)).isEmpty();
        assertThat(rooms.calendar(s)).isEmpty();
        mvc.perform(get("/api/sandboxes/current").header("X-Sandbox-Token", session.token()))
                .andExpect(status().isUnauthorized());
        for (Session valid : List.of(fresh, other)) {
            mvc.perform(get("/api/sandboxes/current").header("X-Sandbox-Token", valid.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.sandboxId").value(valid.sandbox().sandboxId()));
        }
    }

    @Test
    void leastRecentlyActiveIsEvictedAfterRestoreAndExpiredGoesFirst() throws Exception {
        var second = sessions.create(new CreateSandbox(null, 2L));
        var third = sessions.create(new CreateSandbox(null, 3L));
        sql.update(
                "UPDATE hotel.sandbox SET last_active_at=now()-interval '2 days' WHERE"
                        + " sandbox_id=?",
                s);
        sql.update(
                "UPDATE hotel.sandbox SET last_active_at=now()-interval '1 day' WHERE sandbox_id=?",
                second.sandbox().sandboxId());
        mvc.perform(get("/api/sandboxes/current").header("X-Sandbox-Token", session.token()))
                .andExpect(status().isOk());
        var fourth = sessions.create(new CreateSandbox(null, 4L));
        assertThat(boxes.count()).isEqualTo(3);
        assertThat(boxes.get(second.sandbox().sandboxId())).isNull();
        mvc.perform(
                        get("/api/sandboxes/current")
                                .header("X-Sandbox-Token", second.token())
                                .header("Authorization", "Bearer " + session.token()))
                .andExpect(status().isUnauthorized());
        sql.update(
                "UPDATE hotel.sandbox SET expires_at=now() WHERE sandbox_id=?",
                fourth.sandbox().sandboxId());
        sessions.create(new CreateSandbox(null, 5L));
        assertThat(boxes.count()).isEqualTo(3);
        assertThat(boxes.get(s)).isNotNull();
        assertThat(boxes.get(third.sandbox().sandboxId())).isNotNull();
    }

    @Test
    void concurrentAdmissionsCannotExceedTheConfiguredLimit() throws Exception {
        var start = new CyclicBarrier(8);
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Future<Session>> results = new ArrayList<>();
            for (int i = 0; i < 8; i++)
                results.add(
                        pool.submit(
                                () -> {
                                    start.await(5, TimeUnit.SECONDS);
                                    return sessions.create(new CreateSandbox(null, null));
                                }));
            Set<String> tokens = new HashSet<>();
            for (var future : results) tokens.add(future.get(10, TimeUnit.SECONDS).token());
            assertThat(tokens).hasSize(8);
            assertThat(boxes.count()).isEqualTo(3);
            assertThat(tokens.stream().map(sessions::authenticate).filter(Objects::nonNull))
                    .hasSize(3);
        }
    }

    @Test
    void failedSeedRollsBackResetAndSuccessfulResetStartsWithFreshSeed() {
        var tx =
                new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        var policy = new SandboxPolicy(Duration.ofDays(14), 3);
        var failing = org.mockito.Mockito.mock(SeedDataGenerator.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("seed failed"))
                .when(failing)
                .generate(org.mockito.Mockito.any());
        var broken = new SandboxService(boxes, failing, policy, 2, "2026-06-18T15:00:00");
        book("before", request("STD-D", 101, 0, 1, 1));
        assertThatThrownBy(() -> tx.execute(t -> broken.reset(s))).hasMessage("seed failed");
        assertThat(sessions.authenticate(session.token())).isEqualTo(s);
        assertThat(bookings.all(s)).hasSize(1);
        var seeded =
                new SandboxService(
                        boxes,
                        new SeedDataGenerator(service, bookings, clock, boxes, rooms, history, 1),
                        policy,
                        2,
                        "2026-06-18T15:00:00");
        var fresh = Objects.requireNonNull(tx.execute(t -> seeded.reset(s)));
        assertThat(bookings.all(fresh.sandbox().sandboxId()))
                .hasSize(7)
                .allMatch(r -> r.actorType() == VIRTUAL_GUEST);
        assertThat(sessions.authenticate(session.token())).isNull();
    }

    @Test
    void stockHoldsDoNotImplyFixedRoomAssignments() throws Exception {
        var count =
                rooms.products().stream()
                        .filter(p -> p.code().equals("STD-D"))
                        .findFirst()
                        .orElseThrow();
        var total =
                pricing.search(session.sandbox(), today, today.plusDays(1), 2).stream()
                        .filter(o -> o.product().equals(count))
                        .findFirst()
                        .orElseThrow()
                        .totalRooms();
        book("specific", request("STD-D", 101, 0, 1, 2));
        for (int i = 1; i < total; i++) book("hold" + i, request("STD-D", 0, 0, 1, 2));
        mvc.perform(get("/api/operations/room-board").header("X-Sandbox-Token", session.token()))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.products[?(@.product=='STD-D')].vacant")
                                .value(org.hamcrest.Matchers.contains(total)))
                .andExpect(
                        jsonPath("$.products[?(@.product=='STD-D')].unassignedHolds")
                                .value(org.hamcrest.Matchers.contains(total - 1)))
                .andExpect(
                        jsonPath("$.products[?(@.product=='STD-D')].readyNow")
                                .value(org.hamcrest.Matchers.contains(0)))
                .andExpect(jsonPath("$.rooms[0].assigned").value(true))
                .andExpect(jsonPath("$.rooms[1].assigned").value(false))
                .andExpect(jsonPath("$.rooms[1].immediate").value(false));
        mvc.perform(
                        get("/api/rooms/availability")
                                .header("X-Sandbox-Token", session.token())
                                .param("arrival", today.toString())
                                .param("departure", today.plusDays(1).toString())
                                .param("guestCount", "2"))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$[?(@.product.code=='STD-D')].heldBack")
                                .value(org.hamcrest.Matchers.contains(true)))
                .andExpect(
                        jsonPath("$[?(@.product.code=='STD-D')].walkInHeldBack")
                                .value(org.hamcrest.Matchers.contains(true)));
    }

    @Test
    void provisionalBookingHoldsStockAndConfirmsAReadyAlternative() {
        var r = book("hold", request("STD-D", 0, 0, 2, 1));
        assertThat(r.roomProvisional()).isTrue();
        assertThat(r.roomNo()).isEqualTo(101);
        assertThatThrownBy(
                        () -> reserve(VIRTUAL_GUEST, "walk", request("STD-D", 101, 0, 1, 1), true))
                .hasMessage("NO_ROOM_AVAILABLE");
        book("next", request("STD-D", 102, 1, 1, 1));
        bus.execute(
                s,
                SYSTEM,
                "break",
                "FACILITY",
                null,
                101,
                Room.class,
                c -> clock.facility(c, 101, true));
        var arrived = enter(r);
        assertThat(arrived.roomProvisional()).isFalse();
        assertThat(arrived.roomNo()).isEqualTo(103);
        assertThat(rooms.calendar(s))
                .extracting(Assignment::roomNo)
                .containsExactlyInAnyOrder(102, 103);
        assertThat(ops.trace(s, r.reservationNo()))
                .extracting(Trace::eventType)
                .containsSubsequence("ROOM_HELD", "PAYMENT", "ROOM_ASSIGNED", "CHECK_IN");
        assertThat(bookings.ledger(s)).hasSize(2);
    }

    @Test
    void guestInputAndSearchAreAvailableButTraceIsRedacted() throws Exception {
        for (String path : List.of("/api/rooms/availability", "/api/availability")) {
            mvc.perform(
                            get(path)
                                    .header("X-Sandbox-Token", session.token())
                                    .param("arrival", today.toString())
                                    .param("departure", today.plusDays(1).toString())
                                    .param("guestCount", "1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(7));
        }
        var request =
                new Request(
                        "STD-D", today, today.plusDays(2), 2, null, null, "지시문-표식", "  가상테스트-표식  ");
        String json =
                mvc.perform(
                                post("/api/reservations")
                                        .header("X-Sandbox-Token", session.token())
                                        .header("Idempotency-Key", "one")
                                        .contentType("application/json")
                                        .content(history.encode(request)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.guestName").value("가상테스트-표식"))
                        .andExpect(jsonPath("$.specialRequest").value("지시문-표식"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        var no = history.decode(json, Reservation.class).reservationNo();
        var next = new Request("STD-D", today, today.plusDays(2), 2, 102, null, null, "다른가명-표식");
        mvc.perform(
                        patch("/api/reservations/" + no)
                                .header("X-Sandbox-Token", session.token())
                                .header("Idempotency-Key", "two")
                                .contentType("application/json")
                                .content(history.encode(next)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.guestName").value("다른가명-표식"))
                .andExpect(jsonPath("$.roomProvisional").value(false));
        assertThat(
                        sql.queryForObject(
                                "SELECT guest_name FROM hotel.guest WHERE sandbox_id=?",
                                String.class,
                                s))
                .isEqualTo("다른가명-표식");
        assertThat(history.encode(ops.trace(s, no))).doesNotContain("표식");
        assertThat(history.encode(ops.events(s, 0))).doesNotContain("표식");
    }

    @Test
    void apiRejectionsReturnKoreanMessageAndCode() throws Exception {
        var input = request("STE-F", 701, 0, 1, 2);
        book("last", input);
        mvc.perform(
                        post("/api/reservations")
                                .header("X-Sandbox-Token", session.token())
                                .header("Idempotency-Key", "collision")
                                .contentType("application/json")
                                .content(history.encode(input)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_ROOM_AVAILABLE"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("객실")));
        mvc.perform(
                        post("/api/reservations")
                                .header("X-Sandbox-Token", session.token())
                                .header("Idempotency-Key", "malformed")
                                .contentType("application/json")
                                .content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        mvc.perform(get("/api/sandboxes/current"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SANDBOX_TOKEN_REQUIRED"));
    }

    private org.springframework.test.web.servlet.ResultActions observe(String path)
            throws Exception {
        return mvc.perform(
                get("/api/operations/" + path).header("X-Sandbox-Token", session.token()));
    }

    @Test
    void dashboardTracksOpenAlertsAndResolvesThem() throws Exception {
        var current = enter(book("stay", request("STD-D", 101, 0, 1, 1)));
        book("arrive", request("STE-F", 701, 0, 2, 2));
        bus.execute(
                s,
                SYSTEM,
                "fail",
                "FACILITY",
                null,
                701,
                Room.class,
                c -> clock.facility(c, 701, true));
        observe("summary")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metrics.occupancyRate").value(0.04))
                .andExpect(jsonPath("$.workload.arrivalsToday").value(1))
                .andExpect(jsonPath("$.workload.checkedInToday").value(1))
                .andExpect(jsonPath("$.workload.stopped").value(1))
                .andExpect(
                        jsonPath("$.alerts[*].code")
                                .value(
                                        org.hamcrest.Matchers.containsInAnyOrder(
                                                "ALTERNATIVE_ROOM_REVIEW", "OUT_OF_ORDER")));
        bus.execute(
                s,
                SYSTEM,
                "repair",
                "FACILITY",
                null,
                701,
                Room.class,
                c -> clock.facility(c, 701, false));
        advance(20 * 60);
        observe("summary")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.workload.noShows").value(1))
                .andExpect(jsonPath("$.workload.overdue").value(1))
                .andExpect(jsonPath("$.workload.departuresToday").value(1))
                .andExpect(jsonPath("$.alerts.length()").value(1))
                .andExpect(jsonPath("$.alerts[0].code").value("OVERDUE"));
        observe("reservations?view=NO_SHOW")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].roomNo").value(701));
        observe("reservations?view=OVERDUE")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].roomNo").value(101));
        apply(current, "exit", service::checkout);
        observe("summary")
                .andExpect(jsonPath("$.alerts").isEmpty())
                .andExpect(jsonPath("$.workload.waiting").value(1))
                .andExpect(jsonPath("$.workload.checkedOutToday").value(1));
    }

    @Test
    void filterGuestsEventsRoomsAndCalendar() throws Exception {
        reserve(VIRTUAL_GUEST, "virtual", request("DLX-D", 301, 0, 1, 1), false);
        reserve(USER, "walk", request("STD-D", 101, 0, 1, 1), true);
        observe("reservations?actorType=VIRTUAL_GUEST&view=ARRIVAL&status=CONFIRMED")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].roomNo").value(301))
                .andExpect(jsonPath("$[0].guestName").doesNotExist())
                .andExpect(jsonPath("$[0].specialRequest").doesNotExist());
        observe("reservations?view=DEPARTURE&date=2026-06-19&actorType=USER")
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].status").value("CHECKED_IN"));
        observe("reservations?view=IN_HOUSE").andExpect(jsonPath("$.length()").value(1));
        observe("events?actorType=VIRTUAL_GUEST&after=1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].seq").value(2));
        observe("rooms?floor=3&grade=DLX")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[0].floor").value(3))
                .andExpect(jsonPath("$[0].grade").value("DLX"));
        observe("rooms?floor=3&grade=STD").andExpect(jsonPath("$").isEmpty());
        observe("calendar?from=2026-06-19&to=2026-06-19")
                .andExpect(jsonPath("$.length()").value(2));
        observe("calendar?from=2026-06-20&to=2026-06-20").andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void staffAndCleaningBacklogFollowTheClock() throws Exception {
        for (int room = 101; room <= 103; room++) {
            var r = reserve(USER, "walk" + room, request("STD-D", room, 0, 1, 1), true);
            apply(r, "exit" + room, service::checkout);
        }
        advance(1);
        observe("staff")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].role").value("FRONT"))
                .andExpect(jsonPath("$[1].status").value("BUSY"))
                .andExpect(jsonPath("$[1].availableAt").value("2026-06-18T15:26:00"))
                .andExpect(jsonPath("$[2].roomNo").value(102));
        observe("summary")
                .andExpect(jsonPath("$.workload.inProgress").value(2))
                .andExpect(jsonPath("$.workload.waiting").value(1))
                .andExpect(jsonPath("$.alerts[0].code").value("CLEANING_DELAYED"));
        observe("events?actorType=VIRTUAL_STAFF").andExpect(jsonPath("$.length()").value(2));
        observe("events?actorType=SYSTEM")
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[3].eventType").value("CLEANING_DELAYED"));
        advance(50);
        observe("summary")
                .andExpect(jsonPath("$.alerts").isEmpty())
                .andExpect(jsonPath("$.workload.inProgress").value(0));
        observe("staff")
                .andExpect(jsonPath("$[1].status").value("IDLE"))
                .andExpect(jsonPath("$[1].roomNo").isEmpty());
    }

    @Test
    void advanceDepositIsNotRoomRevenueAndNightAuditUsesEachSnapshotPrice() throws Exception {
        var r = book("advance", request("STD-D", 101, 1, 3, 3));
        var paid = stats.daily(s, today, today).getFirst();
        assertThat(paid.netReceipts()).isEqualTo(430000);
        assertThat(paid.revenue()).isZero();
        assertThat(paid.adrKrw()).isNull();
        observe("forecast").andExpect(jsonPath("$[1].bookedKrw").value(150000))
                .andExpect(jsonPath("$[3].bookedKrw").value(130000));
        var other = sessions.create(new CreateSandbox(null, 3L)).sandbox().sandboxId();
        assertThat(stats.forecast(other, today, today.plusDays(6))).allMatch(d -> d.bookedKrw() == 0);
        advance(1440);
        enter(r);
        advance(539);
        assertThat(bookings.metrics(s).revenue()).isZero();
        advance(1);
        assertThat(bookings.metrics(s).revenue()).isEqualTo(150000);
        advance(2880);
        assertThat(stats.daily(s, today, today.plusDays(4)))
                .extracting(Dashboard.PeriodStats::revenue)
                .containsExactly(0L,150000L,150000L,130000L,0L);
        assertThat(ai.revenue(s, boxes.get(s).virtualNow()).totalNetRevenueKrw()).isEqualTo(430000);
        assertThat(bookings.metrics(other).revenue()).isZero();
    }

    @Test
    void unusedNightsAtEarlyDepartureDoNotBecomeFutureRoomSales() {
        var stay = reserve(USER, "early", request("STD-D", 101, 0, 3, 2), true);
        advance(18 * 60);
        apply(stay, "leave", service::checkout);
        advance(2 * 1440);
        var days = stats.daily(s, today, today.plusDays(3));
        assertThat(days).extracting(Dashboard.PeriodStats::revenue).containsExactly(100000L,0L,0L,0L);
        assertThat(days.get(1).feeRevenue()).isEqualTo(240000);
        assertThat(stats.forecast(s, today, today.plusDays(3))).allMatch(d -> d.bookedKrw() == 0);
    }

    @Test
    void dailyUsesActualOccupancyTransactionDatesAndBookingCohorts() throws Exception {
        var stay = reserve(USER, "walk", request("STD-D", 101, 0, 1, 1), true);
        var future = book("future", request("STD-D", 101, 4, 1, 1));
        advance(9 * 60);
        apply(stay, "midnightExit", service::checkout);
        cancel(future);
        observe("daily?from=2026-06-17&to=2026-06-19")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].revenue").value(0))
                .andExpect(jsonPath("$[1].date").value("2026-06-18"))
                .andExpect(jsonPath("$[1].occupancyRate").value(0.04))
                .andExpect(jsonPath("$[1].reservations").value(2))
                .andExpect(jsonPath("$[1].cancellationRate").value(0.5))
                .andExpect(jsonPath("$[1].netReceipts").value(200000))
                .andExpect(jsonPath("$[1].revenue").value(100000))
                .andExpect(jsonPath("$[2].netReceipts").value(-100000))
                .andExpect(jsonPath("$[2].revenue").value(0))
                .andExpect(jsonPath("$[2].occupancyRate").value(0.0))
                .andExpect(jsonPath("$[2].cancellationRate").value(0.0));
    }

    @Test
    void dashboardDoesNotMixSessionsAndRejectsBadFilters() throws Exception {
        reserve(USER, "walk", request("STD-D", 101, 0, 1, 1), true);
        var other = sessions.create(new CreateSandbox(null, 2L));
        for (String path : List.of("reservations", "events", "calendar", "ledger", "cleaning")) {
            mvc.perform(
                            get("/api/operations/" + path)
                                    .header("X-Sandbox-Token", other.token())
                                    .param("sandbox_id", s))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$").isEmpty());
        }
        mvc.perform(get("/api/operations/daily").header("X-Sandbox-Token", other.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].revenue").value(0));
        mvc.perform(get("/api/operations/summary").header("X-Sandbox-Token", other.token()))
                .andExpect(jsonPath("$.metrics.occupied").value(0));
        for (String path :
                List.of(
                        "calendar?from=2026-06-18",
                        "daily?from=2024-01-01",
                        "daily?to=2026-06-19",
                        "events?actorType=BOGUS",
                        "events?after=-1",
                        "reservations?actorType=SYSTEM",
                        "reservations?limit=201")) {
            observe(path)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").isNotEmpty());
        }
    }

    @Test
    void swaggerSpecDocumentsSandboxHeaderRequestsOperationsAndErrors() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.components.securitySchemes.sandbox.name")
                                .value("X-Sandbox-Token"))
                .andExpect(jsonPath("$.components.securitySchemes.sandbox.in").value("header"))
                .andExpect(
                        jsonPath("$.components.schemas.Request.properties.guestName.maxLength")
                                .value(40))
                .andExpect(
                        jsonPath("$.paths['/api/sandboxes/current/reset'].post.responses['401']")
                                .exists())
                .andExpect(jsonPath("$.paths['/api/reservations'].post.responses['409']").exists())
                .andExpect(jsonPath("$.paths['/api/rooms/availability'].get").exists())
                .andExpect(jsonPath("$.paths['/api/operations/summary'].get").exists())
                .andExpect(jsonPath("$.paths['/api/operations/daily'].get").exists())
                .andExpect(jsonPath("$.paths['/api/simulation/next-event'].post").exists())
                .andExpect(
                        jsonPath(
                                        "$.paths['/api/sandboxes/current/events/stream'].get.responses['200'].content['text/event-stream']")
                                .exists())
                .andExpect(
                        jsonPath(
                                        "$.paths['/api/sandboxes/current/events/stream'].get.responses['429']")
                                .exists());
    }

    @Test
    void storedSessionHasOnlyHashAndScheduledPruningRespectsReducedLimit() {
        assertThat(Base64.getUrlDecoder().decode(session.token())).hasSize(32);
        assertThat(
                        sql.queryForObject(
                                """
SELECT token_hash=? AND expires_at-last_active_at=interval '336 hours'
FROM hotel.sandbox WHERE sandbox_id=?
""",
                                Boolean.class,
                                History.hash(session.token()),
                                s))
                .isTrue();
        sessions.create(new CreateSandbox(null, 22L));
        var newest = sessions.create(new CreateSandbox(null, 23L));
        var reduced =
                new SandboxService(
                        boxes,
                        new SeedDataGenerator(service, bookings, clock, boxes, rooms, history, 0),
                        new SandboxPolicy(Duration.ofDays(14), 1),
                        2,
                        "2026-06-18T15:00:00");
        var tx =
                new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        tx.executeWithoutResult(t -> reduced.purge());
        assertThat(boxes.count()).isOne();
        assertThat(sessions.authenticate(newest.token())).isEqualTo(newest.sandbox().sandboxId());
        assertThat(sessions.authenticate(session.token())).isNull();
    }

    @Test
    void legacyReservationFingerprintCanStillBeReplayed() {
        var input = request("STD-D", 101, 0, 1, 1);
        var r = book("existing", input);
        record Legacy(
                String product,
                LocalDate arrival,
                LocalDate departure,
                int guestCount,
                Integer roomNo,
                String policy,
                String specialRequest) {}
        var legacy = new Legacy("STD-D", today, today.plusDays(1), 1, 101, "STANDARD", null);
        String fingerprint =
                History.hash(history.encode(Arrays.asList(USER, "BOOK", null, legacy)));
        sql.update(
                """
                UPDATE hotel.command_receipt SET fingerprint=?,response=response-'roomProvisional'
                WHERE sandbox_id=? AND request_key='existing'
                """,
                fingerprint,
                s);
        assertThat(book("existing", input)).isEqualTo(r);
        assertThat(bookings.ledger(s)).hasSize(1);
    }

    private org.springframework.test.web.servlet.ResultActions control(String path, Object body)
            throws Exception {
        var req =
                post("/api/simulation/" + path)
                        .header("X-Sandbox-Token", session.token())
                        .header("Idempotency-Key", UUID.randomUUID().toString());
        if (body != null) req.contentType("application/json").content(history.encode(body));
        return mvc.perform(req);
    }

    @Test
    void simulationControlsEnforceBoundsAndSeedChoice() throws Exception {
        assertThat(boxes.get(s).simSpeed()).isEqualTo(1);
        assertThat(boxes.get(s).simState()).isEqualTo("RUNNING");
        control("pause", null).andExpect(jsonPath("$.simState").value("PAUSED"));
        for (double speed : List.of(0.5, 1.0, 2.0, 3.0)) {
            control("speed", Map.of("speed", speed))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.simSpeed").value(speed))
                    .andExpect(jsonPath("$.simState").value("PAUSED"));
        }
        for (double speed : List.of(0.0, 0.25, 1.5, 4.0, 60.0, 360.0))
            control("speed", Map.of("speed", speed)).andExpect(status().isBadRequest());
        control("advance", Map.of("minutes", 10081)).andExpect(status().isBadRequest());
        control("advance", Map.of("target", "2026-06-25T15:00:01"))
                .andExpect(status().isBadRequest());
        control("advance", Map.of("target", "2026-06-18T14:00:00"))
                .andExpect(status().isBadRequest());
        control("advance", Map.of("minutes", 60, "target", "2026-06-18T16:00:00"))
                .andExpect(status().isBadRequest());
        assertThat(boxes.get(s).virtualNow()).isEqualTo(today.atTime(15, 0));
        control("advance", Map.of("target", "2026-06-25T15:00:00")).andExpect(status().isOk());
        control("next-day", null).andExpect(jsonPath("$.virtualNow").value("2026-06-26T09:00:00"));
        control("next-day?time=10:45", null)
                .andExpect(jsonPath("$.virtualNow").value("2026-06-27T10:45:00"));
        control("play", null)
                .andExpect(jsonPath("$.simState").value("RUNNING"))
                .andExpect(jsonPath("$.simSpeed").value(3.0));
        var restored =
                control("reset", null)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.sandbox.seed").value(1))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        session = history.decode(restored, Session.class);
        assertThat(boxes.get(s)).isNull();
        control("reset?sameSeed=false", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sandbox.seed").value(org.hamcrest.Matchers.not(1)));
    }

    @Test
    void queuedEventsSurviveNextEventNextDayAnd24HourJump() throws Exception {
        var stay = reserve(USER, "walk", request("DLX-D", 301, 0, 1, 3), true);
        apply(stay, "exit", service::checkout);
        var absent = book("absent", request("STD-D", 101, 0, 2, 1));
        control("next-event", null)
                .andExpect(jsonPath("$.virtualNow").value("2026-06-18T15:01:00"));
        assertThat(ops.tasks(s).getFirst().status()).isEqualTo("IN_PROGRESS");
        control("next-day", null).andExpect(status().isOk());
        assertThat(ops.tasks(s)).isEmpty();
        assertThat(ops.trace(s, stay.reservationNo()))
                .filteredOn(t -> t.eventType().equals("CLEANING_DONE"))
                .extracting(Trace::virtualAt)
                .containsExactly(today.atTime(15, 36));
        control("advance", Map.of("minutes", 1440)).andExpect(status().isOk());
        assertThat(bookings.get(s, absent.reservationNo()).status()).isEqualTo(Status.NO_SHOW);
        assertThat(ops.trace(s, absent.reservationNo()))
                .filteredOn(t -> t.eventType().equals("NO_SHOW"))
                .extracting(Trace::virtualAt)
                .containsExactly(today.plusDays(1).atTime(11, 0));
    }

    @Test
    void oversizedBatchRollsBackWithoutLosingEvents() throws Exception {
        sql.update(
                """
INSERT INTO hotel.simulation_event(sandbox_id,due_at,priority,event_key,kind)
SELECT ?,timestamp '2026-06-18 15:01',40,'load/'||n,'DISPATCH' FROM generate_series(1,5001) n
""",
                s);
        control("advance", Map.of("minutes", 60))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVENT_LIMIT"));
        assertThat(boxes.get(s).virtualNow()).isEqualTo(today.atTime(15, 0));
        assertThat(
                        sql.queryForObject(
                                "SELECT count(*) FROM hotel.simulation_event WHERE sandbox_id=?",
                                Integer.class,
                                s))
                .isEqualTo(5001);
    }

    @Test
    void workspaceReadsAreScopedAndIncludeDelayedStaysAndCompletedCleaning() throws Exception {
        var stay = reserve(USER, "walk", request("STD-D", 101, 0, 1, 1), true);
        String path = "reservations/" + stay.reservationNo();
        observe(path)
                .andExpect(jsonPath("$.roomNo").value(101))
                .andExpect(jsonPath("$.specialRequest").doesNotExist())
                .andExpect(jsonPath("$.guestName").doesNotExist());
        var other = sessions.create(new CreateSandbox(null, 32L));
        mvc.perform(get("/api/operations/" + path).header("X-Sandbox-Token", other.token()))
                .andExpect(status().isNotFound());
        advance(2880);
        observe("schedule?from=2026-06-20&to=2026-06-21")
                .andExpect(jsonPath("$[0].overdue").value(true));
        apply(stay, "exit", service::checkout);
        advance(30);
        observe("cleaning/completed").andExpect(jsonPath("$[0].roomNo").value(101));
        mvc.perform(
                        get("/api/operations/cleaning/completed")
                                .header("X-Sandbox-Token", other.token()))
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void reportsSeparateRetainedFeesAndWalkIns() throws Exception {
        var stay = reserve(USER, "walk", request("STD-D", 101, 0, 1, 1), true);
        observe("reservations/" + stay.reservationNo()).andExpect(jsonPath("$.walkIn").value(true));
        var r = book("book", request("STD-T", 201, 0, 1, 1));
        observe("reservations/" + r.reservationNo()).andExpect(jsonPath("$.walkIn").value(false));
        var changed =
                apply(r, "edit", (c, b) -> service.change(c, b, request("STD-T", 201, 0, 2, 1)));
        apply(changed, "cancel", (c, b) -> service.cancel(c, b, false));
        observe("penalties")
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].amount").value(55000));
    }

    @Test
    void missingModelIsNotReportedAsMissingHotelData() throws Exception {
        for (String question : List.of("무슨 뜻이지", "우리 직원들은 어떻게 움직여?")) {
            mvc.perform(
                            post("/api/ai/chat")
                                    .header("X-Sandbox-Token", session.token())
                                    .contentType("application/json")
                                    .content("{\"question\":\"" + question + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.metadata.reason").value("UNAVAILABLE"))
                    .andExpect(
                            jsonPath("$.answer")
                                    .value(org.hamcrest.Matchers.containsString("연결된 AI 모델")));
        }
    }

    @Test
    void noModelKeysReturnsLocalSummaryAndRestoresChat() throws Exception {
        mvc.perform(
                        post("/api/ai/chat")
                                .header("X-Sandbox-Token", session.token())
                                .contentType("application/json")
                                .content(
                                        "{\"question\":\"운영 현황\",\"freeNoticeAcknowledged\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metadata.apiType").value("FALLBACK"))
                .andExpect(jsonPath("$.metadata.estimatedUsd").value(0.0))
                .andExpect(jsonPath("$.hotelName").value(session.sandbox().hotelName()));
        mvc.perform(get("/api/ai/chat/history").header("X-Sandbox-Token", session.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].response.metadata.model").value("rules"));
        mvc.perform(get("/api/ops-admin/ai/status").header("X-Sandbox-Token", session.token()))
                .andExpect(status().isForbidden());
    }

    @Test
    void standardDoubleIncludesOneExtraBedForThreeGuestsOnly() {
        var product = rooms.product("STD-D");
        assertThat(product.standardOccupancy()).isEqualTo(2);
        assertThat(product.maxOccupancy()).isEqualTo(3);
        var booking = book("three", request("STD-D", 101, 0, 1, 3));
        assertThat(booking.roomTotal()).isEqualTo(130000);
        assertThat(booking.extraBedApplied()).isTrue();
        assertThat(booking.cleaningMinutes()).isEqualTo(30);
        for (Actor actor : List.of(USER, VIRTUAL_GUEST))
            assertThatThrownBy(
                            () ->
                                    reserve(
                                            actor,
                                            actor.name(),
                                            request("STD-D", 102, 0, 1, 4),
                                            true))
                    .hasMessage("CAPACITY_EXCEEDED");
        assertThat(pricing.search(boxes.get(s), today, today.plusDays(1), 4))
                .noneMatch(o -> o.product().code().equals("STD-D"));
        assertThat(pricing.search(boxes.get(s), today, today.plusDays(1), 5)).isEmpty();
    }

    private Reservation customerPlan(String path, String key, Request input) throws Exception {
        var response =
                mvc.perform(
                                post("/api/" + path)
                                        .header("X-Sandbox-Token", session.token())
                                        .header("Idempotency-Key", key)
                                        .contentType("application/json")
                                        .content(history.encode(input)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse();
        return history.decode(
                response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8),
                Reservation.class);
    }

    @Test
    void plannedUserArrivalAndDepartureRunThroughTheSameBillingAndCleaningRules() throws Exception {
        var input = request("STD-D", 101, 1, 1, 3);
        var path = "reservations?events=EARLY,LATE,EXTEND,OVERDUE";
        var r = customerPlan(path, "group", input);
        String no = r.reservationNo();
        assertThat(customerPlan(path, "group", input).reservationNo()).isEqualTo(no);
        assertThat(r.status()).isEqualTo(Status.CONFIRMED);
        advance(18 * 60);
        var entered = bookings.get(s, no);
        assertThat(entered.enteredAt()).isEqualTo(today.plusDays(1).atTime(9, 0));
        assertThat(entered.dueAt()).isEqualTo(today.plusDays(3).atTime(13, 0));
        assertThat(entered.bill()).isGreaterThan(r.bill());
        advance(52 * 60);
        assertThat(bookings.get(s, no).overdue()).isTrue();
        assertThat(ops.tasks(s)).isEmpty();
        advance(60);
        assertThat(bookings.get(s, no).status()).isEqualTo(Status.COMPLETED);
        assertThat(ops.tasks(s)).extracting(Task::reservationNo).containsExactly(no);
        assertThat(ops.trace(s, no))
                .filteredOn(t -> t.actorType() == USER)
                .extracting(Trace::eventType)
                .contains("USER_PLAN", "EARLY_CHECK_IN", "EXTENDED", "LATE_CHECK_OUT", "CHECK_OUT");
        assertThat(bookings.balance(s, no)).isEqualTo(bookings.get(s, no).bill());
    }

    @Test
    void explicitPlansFollowRevisedDueTimesAndAreClearedOnCancellationOrCheckout()
            throws Exception {
        var r =
                customerPlan(
                        "reservations?events=EARLY", "planned", request("STD-D", 101, 1, 1, 2));
        cancel(r);
        assertThat(ops.hasPlan(s, "user/" + r.reservationNo())).isFalse();
        var walk =
                customerPlan(
                        "walk-ins?events=OVERDUE", "immediate", request("STD-D", 101, 0, 1, 2));
        var updated = apply(walk, "late", (c, b) -> service.late(c, b, 13));
        advance(21 * 60);
        assertThat(bookings.get(s, walk.reservationNo()).overdue()).isFalse();
        apply(updated, "leave", service::checkout);
        assertThat(ops.hasPlan(s, "user/" + walk.reservationNo())).isFalse();
        advance(4 * 60);
        assertThat(bookings.get(s, r.reservationNo()).status()).isEqualTo(Status.CANCELLED);
    }

    private CrisisService.Result crisis(String scenario) throws Exception {
        String json =
                control("presets/" + scenario, null)
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return history.decode(json, CrisisService.Result.class);
    }

    @Test
    void crisisRushAndFailureReportActualRoomNumbersAndReservationReviews() throws Exception {
        var rush = crisis("RUSH");
        assertThat(rush.affected())
                .hasSize(5)
                .extracting(CrisisService.Impact::roomNo)
                .doesNotHaveDuplicates();
        assertThat(rush.affected())
                .extracting(CrisisService.Impact::action)
                .contains("CHECK_IN", "WALK_IN");
        for (var row : rush.affected()) {
            Reservation r = bookings.get(s, row.reservationNo());
            assertThat(r.roomNo()).isEqualTo(row.roomNo());
            assertThat(r.status()).isEqualTo(Status.CHECKED_IN);
            assertThat(r.actorType()).isEqualTo(VIRTUAL_GUEST);
        }
        var failure = crisis("FACILITY");
        var first = failure.affected().getFirst();
        assertThat(ops.trace(s, first.reservationNo()))
                .extracting(Trace::eventType)
                .contains("ALTERNATIVE_ROOM_REVIEW");
        var now = boxes.get(s).virtualNow();
        assertThat(rooms.rooms(s, "", now, now.plusHours(1), ""))
                .anyMatch(
                        r ->
                                r.roomNo() == first.roomNo()
                                        && r.facilityStatus().equals("OUT_OF_ORDER")
                                        && r.saleStatus().equals("STOPPED"));
        assertThat(now).isEqualTo(today.atTime(15, 0));
    }

    @Test
    void instantBottleneckLeavesActualOverdueAndWaitingRoomsAtThreePm() throws Exception {
        control("pause", null);
        var result = crisis("CLEANING");
        assertThat(result.sandbox().virtualNow()).isEqualTo(today.plusDays(2).atTime(15, 0));
        assertThat(result.sandbox().simState()).isEqualTo("PAUSED");
        assertThat(result.affected())
                .extracting(CrisisService.Impact::action)
                .contains("CLEANING", "OVERDUE", "READY_DELAYED");
        assertThat(ops.tasks(s)).extracting(Task::status).contains("IN_PROGRESS", "WAITING");
        assertThat(bookings.all(s)).anyMatch(r -> r.overdue() && r.status() == Status.CHECKED_IN);
    }

    @Test
    void fullCatalogRequiresSessionAndIncludesIneligibleProducts() throws Exception {
        mvc.perform(get("/api/rooms/products"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SANDBOX_TOKEN_REQUIRED"));
        mvc.perform(get("/api/rooms/products").header("X-Sandbox-Token", "invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/rooms/products").header("X-Sandbox-Token", session.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(7))
                .andExpect(
                        jsonPath("$[?(@.code=='STD-D')].maxOccupancy")
                                .value(org.hamcrest.Matchers.contains(3)));
        mvc.perform(
                        get("/api/rooms/availability")
                                .param("arrival", today.toString())
                                .param("departure", today.plusDays(1).toString())
                                .param("guestCount", "10")
                                .header("X-Sandbox-Token", session.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    private Dashboard.PeriodStats[] periods(String unit, String from, String to) throws Exception {
        var result =
                mvc.perform(
                                get("/api/operations/statistics")
                                        .header("X-Sandbox-Token", session.token())
                                        .param("from", from)
                                        .param("to", to)
                                        .param("granularity", unit))
                        .andExpect(status().isOk())
                        .andReturn();
        return history.decode(
                result.getResponse().getContentAsString(), Dashboard.PeriodStats[].class);
    }

    @Test
    void statisticsGroupPaymentsRefundsWeightedCancellationsAndActualNoShowDay() throws Exception {
        var stay = reserve(USER, "entered", request("STD-D", 101, 0, 2, 2), true);
        var paidStay = apply(stay, "late", (c, r) -> service.late(c, r, 13));
        var absent = book("absent", request("STD-D", 102, 0, 3, 2));
        advance(1440);
        var cancelled = book("future", request("STD-D", 103, 5, 1, 2));
        cancel(cancelled);
        apply(stay, "leave", service::checkout);
        long charged = paidStay.bill() + absent.bill() + cancelled.bill();
        long returned =
                cancelled.bill() + absent.bill() - bookings.balance(s, absent.reservationNo());
        var daily = periods("DAILY", "2026-06-18", "2026-06-19");
        assertThat(daily)
                .extracting(Dashboard.PeriodStats::period)
                .containsExactly("2026-06-18", "2026-06-19");
        assertThat(daily[0].noShows()).isZero();
        assertThat(daily[1].noShows()).isOne();
        assertThat(daily[1].netReceipts()).isNegative();
        assertThat(daily[1].revenue()).isEqualTo(120000);
        assertThat(daily[1].feeRevenue()).isEqualTo(100000);
        assertThat(daily[0].feeRevenue()).isEqualTo(20000);
        assertThat(daily[0].occupancyRate()).isEqualTo(1d / 25);
        assertThat(daily[1].occupancyRate()).isZero();
        for (String unit : List.of("MONTHLY", "QUARTERLY", "YEARLY")) {
            var rows = periods(unit, "2026-06-18", "2026-06-19");
            assertThat(rows).hasSize(1);
            var row = rows[0];
            assertThat(row.date()).isEqualTo(today);
            assertThat(row.endDate()).isEqualTo(today.plusDays(1));
            assertThat(row.occupancyRate()).isEqualTo(1d / 50);
            assertThat(row.payments()).isEqualTo(charged);
            assertThat(row.refunds()).isEqualTo(returned);
            assertThat(row.netReceipts()).isEqualTo(charged - returned);
            assertThat(row.revenue()).isEqualTo(220000);
            assertThat(row.revenue() + row.feeRevenue()).isEqualTo(row.netReceipts());
            assertThat(row.adrKrw()).isEqualTo(110000);
            assertThat(row.revParKrw()).isEqualTo(4400);
            assertThat(row.reservations()).isEqualTo(3);
            assertThat(row.cancelled()).isOne();
            assertThat(row.cancellationRate()).isEqualTo(1d / 3);
            assertThat(row.noShows()).isOne();
        }
    }

    @Test
    void statisticsValidateUnitsAndKeepEmptyPeriodsAcrossCalendarBoundaries() throws Exception {
        String from = "2025-12-31", to = "2026-04-01";
        assertThat(periods("MONTHLY", from, to))
                .extracting(Dashboard.PeriodStats::period)
                .containsExactly("2025-12", "2026-01", "2026-02", "2026-03", "2026-04");
        assertThat(periods("QUARTERLY", from, to))
                .extracting(Dashboard.PeriodStats::period)
                .containsExactly("2025-Q4", "2026-Q1", "2026-Q2");
        var years = periods("YEARLY", from, to);
        assertThat(years).extracting(Dashboard.PeriodStats::period).containsExactly("2025", "2026");
        assertThat(years)
                .allMatch(
                        r ->
                                r.occupancyRate() == 0
                                        && r.cancellationRate() == 0
                                        && r.revenue() == 0);
        for (String path : List.of("daily", "statistics")) {
            mvc.perform(get("/api/operations/" + path).header("X-Sandbox-Token", session.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].period").value(today.toString()));
            mvc.perform(
                            get("/api/operations/" + path)
                                    .header("X-Sandbox-Token", session.token())
                                    .param("granularity", "WEEKLY"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
    }
}
