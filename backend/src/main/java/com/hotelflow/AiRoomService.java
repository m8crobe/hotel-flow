package com.hotelflow;

import static com.hotelflow.AiRoomQuestion.*;
import static com.hotelflow.Hotel.*;
import static com.hotelflow.Problem.found;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/** Scope every answer to a single read-only hotel snapshot. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class AiRoomService {
    private final InventoryMapper inventory;
    private final SandboxMapper boxes;
    private final Pricing pricing;

    AiRoomService(InventoryMapper inventory, SandboxMapper boxes, Pricing pricing) {
        this.inventory = inventory;
        this.boxes = boxes;
        this.pricing = pricing;
    }

    record Reply(
            String hotelName,
            LocalDateTime at,
            String reason,
            String answer,
            String section,
            Object evidence) {}

    record Rate(
            String product,
            String name,
            long priceKrw,
            LocalDate arrival,
            int guestCount,
            int nights,
            long available,
            long readyNow) {}

    Reply lookup(SandboxContext context, AiRoomQuestion question) {
        var box = found(boxes.get(context.id()));
        if (question.condition() != null) return status(box, question);
        var stay = AiRoomQuestion.stay(question.text(), box.virtualNow().toLocalDate());
        if (stay.isEmpty())
            return new Reply(
                    box.hotelName(),
                    box.virtualNow(),
                    "ROOM_CONDITIONS",
                    "가상 오늘부터 1년 이내의 입실일과 1~4인, 1~31박 범위로 알려 주세요.",
                    "",
                    List.of());
        return rates(box, question, stay.get());
    }

    private Reply status(Sandbox box, AiRoomQuestion question) {
        var products =
                inventory.products().stream()
                        .filter(question::includes)
                        .map(Product::code)
                        .collect(Collectors.toSet());
        var state = question.condition();
        var rooms =
                inventory
                        .rooms(
                                box.sandboxId(),
                                "",
                                box.virtualNow(),
                                box.virtualNow().plusSeconds(1),
                                "")
                        .stream()
                        .filter(r -> products.contains(r.product()))
                        .filter(state::matches)
                        .toList();
        var label = state.label + " 객실";
        String text =
                rooms.isEmpty()
                        ? "현재 " + label + "은 없습니다."
                        : "현재 " + label + "은 " + rooms.size() + "실입니다. " + numbers(rooms);
        if (state == Condition.CLEAN && !rooms.isEmpty()) {
            var vacant = rooms.stream().filter(Room::vacant).toList();
            text =
                    "청소 완료 "
                            + rooms.size()
                            + "실 중 공실은 "
                            + vacant.size()
                            + "실"
                            + (vacant.isEmpty() ? "" : " (" + numbers(vacant) + ")")
                            + "이고, "
                            + (rooms.size() - vacant.size())
                            + "실은 투숙 중입니다.";
        }
        record Status(int room, boolean vacant) {}
        return new Reply(
                box.hotelName(),
                box.virtualNow(),
                "ROOM_STATUS",
                text,
                label,
                rooms.stream().map(r -> new Status(r.roomNo(), r.vacant())).toList());
    }

    private static String numbers(List<Room> rooms) {
        return rooms.stream().map(r -> r.roomNo() + "호").collect(Collectors.joining(", "));
    }

    private Reply rates(Sandbox box, AiRoomQuestion question, Stay stay) {
        var offers =
                pricing.search(box, stay.arrival(), stay.departure(), stay.guests()).stream()
                        .filter(o -> question.includes(o.product()))
                        .filter(o -> !question.availableOnly() || o.available() > 0)
                        .sorted(Comparator.comparingLong(o -> o.quote().total()))
                        .toList();
        if (offers.isEmpty())
            return new Reply(
                    box.hotelName(),
                    box.virtualNow(),
                    "ROOM_QUOTE",
                    "해당 날짜와 인원 조건에 맞는 객실 상품이 없습니다.",
                    "객실 요금",
                    List.of());
        if (question.sort() != Sort.ALL) {
            long target =
                    (question.sort() == Sort.HIGHEST ? offers.getLast() : offers.getFirst())
                            .quote()
                            .total();
            offers = offers.stream().filter(o -> o.quote().total() == target).toList();
        }
        String basis = stay.guests() + "인 " + stay.nights() + "박";
        var names = offers.stream().map(o -> o.product().name()).collect(Collectors.joining(", "));
        var rows =
                question.firstDate()
                        ? firstRates(inventory, pricing, box, offers, stay)
                        : prices(box, offers, stay.arrival(), stay);
        if (rows.isEmpty())
            return new Reply(
                    box.hotelName(),
                    box.virtualNow(),
                    "ROOM_NEXT",
                    names + "은 현재 일정과 판매 상태로는 향후 1년 내 " + basis + " 예약 가능일이 없습니다.",
                    "입실 가능일",
                    List.of());
        LocalDate arrival = rows.getFirst().arrival();
        String prices =
                rows.stream()
                        .map(
                                r ->
                                        r.name()
                                                + " "
                                                + AiDialogue.won(r.priceKrw())
                                                + (question.showStock()
                                                        ? " (예약 가능 " + r.available() + "실)"
                                                        : ""))
                        .collect(Collectors.joining(", "));
        String text;
        if (question.firstDate()) {
            boolean today = arrival.equals(box.virtualNow().toLocalDate());
            String time =
                    today && rows.stream().anyMatch(r -> r.readyNow() > 0)
                            ? "지금 바로 입실할 수 있습니다."
                            : today && box.virtualNow().toLocalTime().getHour() >= 15
                                    ? "현재 즉시 입실 가능한 호실은 없습니다."
                                    : "정규 입실은 15시입니다.";
            text = basis + " 기준 가장 빠른 예약 가능일은 " + arrival + "입니다. " + prices + "이며 " + time;
        } else {
            String prefix = stay.rolledYear() ? "올해 해당 날짜가 지나 다음 해 요금으로 조회했습니다. " : "";
            String selection =
                    question.sort() == Sort.HIGHEST
                            ? "가장 비싼 상품은 "
                            : question.sort() == Sort.LOWEST ? "가장 저렴한 상품은 " : "";
            text = prefix + arrival + " 입실, " + basis + " 기준 " + selection + prices + "입니다.";
            if (!question.showStock() && rows.size() == 1 && rows.getFirst().available() == 0)
                text += " 해당 날짜에는 예약할 수 없습니다.";
        }
        if (!question.factual()) text = "객실 요금을 기준으로 보면 " + text;
        return new Reply(
                box.hotelName(),
                box.virtualNow(),
                question.firstDate() ? "ROOM_NEXT" : "ROOM_QUOTE",
                text,
                arrival + " · " + basis,
                rows);
    }

    static List<Rate> firstRates(
            InventoryMapper inventory,
            Pricing pricing,
            Sandbox box,
            List<Offer> offers,
            Stay stay) {
        LocalDate arrival = stay.arrival();
        if (offers.stream().noneMatch(o -> o.available() > 0)) {
            var first =
                    RoomAvailability.firstArrival(inventory, box, offers, arrival, stay.nights());
            if (first.isEmpty()) return List.of();
            arrival = first.get();
            var codes = offers.stream().map(o -> o.product().code()).collect(Collectors.toSet());
            offers =
                    pricing
                            .search(box, arrival, arrival.plusDays(stay.nights()), stay.guests())
                            .stream()
                            .filter(o -> codes.contains(o.product().code()))
                            .toList();
        }
        return prices(box, offers.stream().filter(o -> o.available() > 0).toList(), arrival, stay);
    }

    private static List<Rate> prices(
            Sandbox box, List<Offer> offers, LocalDate arrival, Stay stay) {
        List<Rate> rows = new ArrayList<>();
        for (var offer : offers) {
            rows.add(
                    new Rate(
                            offer.product().code(),
                            offer.product().name(),
                            offer.quote().total(),
                            arrival,
                            stay.guests(),
                            stay.nights(),
                            offer.available(),
                            arrival.equals(box.virtualNow().toLocalDate()) ? offer.readyNow() : 0));
        }
        return rows;
    }
}
