package com.hotelflow;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class Hotel {
    private Hotel() {}

    public enum Actor {
        USER,
        VIRTUAL_GUEST,
        VIRTUAL_STAFF,
        SYSTEM
    }

    public enum Status {
        CONFIRMED,
        CHECKED_IN,
        COMPLETED,
        CANCELLED,
        NO_SHOW
    }

    public record Sandbox(
            String sandboxId,
            String hotelName,
            LocalDateTime virtualNow,
            long seed,
            String simState,
            double simSpeed) {}

    public record Session(String token, Sandbox sandbox) {
        @Override
        public String toString() {
            return "Session[sandbox=" + sandbox + "]";
        }
    }

    @Schema(example = "{\"seed\": 42}")
    public record CreateSandbox(String hotelName, Long seed) {}

    public record Rename(String hotelName) {}

    public record Product(
            String code,
            String grade,
            String roomType,
            String name,
            int standardOccupancy,
            int maxOccupancy,
            int basePrice,
            int extraBedFee,
            int cleaningMinutes,
            int extraCleaningMinutes) {}

    public record Rule(
            int version,
            int weekendPct,
            int peakPct,
            int offPct,
            int earlyMorning,
            int earlyAfternoon,
            int lateHour,
            int overdueFee) {}

    public record Policy(String code, int cutoffHour, int penaltyPct, boolean refundable) {}

    public record Night(
            LocalDate date,
            String product,
            int basePrice,
            int weekendCharge,
            int seasonPct,
            int extraBedFee,
            int ruleVersion,
            long total) {}

    public record Quote(
            List<Night> nights, long total, boolean extraBedApplied, int cleaningMinutes) {}

    public record Offer(
            Product product,
            Quote quote,
            long vacant,
            long readyNow,
            long available,
            long secured,
            long stopped,
            int totalRooms) {}

    @Schema(
            example =
                    "{\"product\": \"STD-D\", \"arrival\": \"2026-06-18\", \"departure\":"
                            + " \"2026-06-19\", \"guestCount\": 2, \"policy\": \"STANDARD\"}")
    public record Request(
            @Schema(example = "STD-D") String product,
            @Schema(example = "2026-06-18") LocalDate arrival,
            @Schema(example = "2026-06-19") LocalDate departure,
            @Schema(example = "2") int guestCount,
            @Schema(description = "사전 예약에서 생략하면 상품 재고만 확보하고 입실 시 호실을 확정합니다.") Integer roomNo,
            @Schema(
                            allowableValues = {"STANDARD", "NON_REFUNDABLE"},
                            example = "STANDARD")
                    String policy,
            @Schema(description = "선택 입력. 실제 개인정보 입력 금지", maxLength = 200) String specialRequest,
            // Omit absent names to retain the request fingerprint of pre-upgrade clients.
            @JsonInclude(JsonInclude.Include.NON_NULL)
                    @Schema(description = "선택 입력. 가상 고객명만 사용", maxLength = 40)
                    String guestName) {
        public Request {
            if (guestName != null) guestName = guestName.isBlank() ? null : guestName.strip();
        }
    }

    @Schema(example = "{\"product\": \"DLX-D\", \"departure\": \"2026-06-20\"}")
    public record Move(String product, Integer roomNo, LocalDate departure) {}

    @Schema(example = "{\"departure\": \"2026-06-20\"}")
    public record Extension(LocalDate departure) {}

    @Schema(example = "{\"hour\": 14}")
    public record Late(int hour) {}

    @Schema(example = "{\"minutes\": 60}")
    public record Advance(
            Long minutes, @JsonInclude(JsonInclude.Include.NON_NULL) LocalDateTime target) {}

    public record Effect(long penalty, long refund, long additional) {}

    public record Reservation(
            String reservationNo,
            Actor actorType,
            String guestName,
            String specialRequest,
            String product,
            int roomNo,
            int guestCount,
            boolean extraBedApplied,
            int cleaningMinutes,
            LocalDate arrivalDate,
            LocalDateTime dueAt,
            LocalDateTime guaranteeUntil,
            LocalDateTime enteredAt,
            LocalDateTime exitedAt,
            Status status,
            long roomTotal,
            long fees,
            JsonNode priceSnapshot,
            String policyCode,
            int cutoffHour,
            int penaltyPct,
            boolean refundable,
            boolean overdue,
            boolean readyDelayed,
            LocalDateTime arrivedAt,
            String recoveredFrom,
            @Schema(description = "true이면 roomNo는 재고 확보를 위한 임시 호실입니다.") boolean roomProvisional) {
        long bill() {
            return roomTotal + fees;
        }

        Policy policy() {
            return new Policy(policyCode, cutoffHour, penaltyPct, refundable);
        }
    }

    public record Room(
            int roomNo,
            String product,
            String occupancyStatus,
            String cleaningStatus,
            String facilityStatus,
            String saleStatus,
            boolean reserved,
            boolean delayed,
            int floor,
            String grade) {
        boolean vacant() {
            return occupancyStatus.equals("VACANT");
        }

        boolean open() {
            return saleStatus.equals("OPEN") && facilityStatus.equals("NORMAL");
        }

        boolean ready() {
            return open() && vacant() && cleaningStatus.equals("CLEAN");
        }

        boolean available() {
            return open() && !reserved && !delayed;
        }
    }

    public record Assignment(
            String reservationNo,
            int roomNo,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            boolean active,
            boolean roomProvisional) {}

    public record Task(
            long taskId,
            String reservationNo,
            int roomNo,
            Integer staffId,
            String status,
            int priority,
            int minutes,
            LocalDateTime queuedAt,
            LocalDateTime expectedStart,
            LocalDateTime expectedEnd) {}

    public record Trace(
            long seq,
            String reservationNo,
            LocalDateTime virtualAt,
            Actor actorType,
            String eventType,
            JsonNode beforeData,
            JsonNode afterData,
            String result,
            String screenKey,
            String correlationId) {}

    public record Scheduled(
            long seq,
            LocalDateTime dueAt,
            String eventKey,
            String kind,
            String reservationNo,
            String argument) {}

    public record Payment(String reservationNo, String kind, long amount, LocalDateTime paidAt) {}

    public record Metrics(
            long rooms,
            long occupied,
            double occupancyRate,
            long revenue,
            long reservations,
            long cancelled,
            double cancellationRate) {}

    public record Receipt(String fingerprint, String response) {}

    public record Context(String s, LocalDateTime now, Actor actor, String key) {
        Context as(Actor next) {
            return new Context(s, now, next, key);
        }
    }
}
