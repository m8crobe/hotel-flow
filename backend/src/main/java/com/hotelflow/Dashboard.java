package com.hotelflow;

import static com.hotelflow.Hotel.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Read-only views. Keep names, notes and payment keys out of operations responses. */
final class Dashboard {
    private Dashboard() {}

    enum View {
        ALL,
        ARRIVAL,
        DEPARTURE,
        IN_HOUSE,
        NO_SHOW,
        OVERDUE
    }

    record Summary(
            LocalDateTime virtualNow, Metrics metrics, Workload workload, List<Alert> alerts) {}

    record Workload(
            long arrivalsToday,
            long departuresToday,
            long checkedInToday,
            long checkedOutToday,
            long noShows,
            long overdue,
            long waiting,
            long inProgress,
            long stopped,
            double averageCleaningWaitMinutes) {}

    record Alert(String code, int roomNo, String reservationNo) {}

    record Stay(
            String reservationNo,
            Actor actorType,
            Status status,
            String product,
            int roomNo,
            boolean roomProvisional,
            int guestCount,
            LocalDate arrivalDate,
            LocalDateTime dueAt,
            LocalDateTime enteredAt,
            LocalDateTime exitedAt,
            LocalDateTime arrivedAt,
            boolean walkIn,
            boolean overdue,
            boolean readyDelayed) {}

    record Staff(
            int staffId,
            String role,
            String status,
            Integer roomNo,
            Long taskId,
            LocalDateTime availableAt) {}

    enum Granularity {
        DAILY("YYYY-MM-DD"),
        MONTHLY("YYYY-MM"),
        QUARTERLY("YYYY-\"Q\"Q"),
        YEARLY("YYYY");

        final String pattern;

        Granularity(String pattern) {
            this.pattern = pattern;
        }
    }

    record PeriodStats(
            String period,
            LocalDate date,
            LocalDate endDate,
            double occupied,
            double occupancyRate,
            long payments,
            long refunds,
            long revenue,
            long reservations,
            long cancelled,
            double cancellationRate,
            long noShows,
            int historicalDays,
            long feeRevenue,
            long netReceipts,
            long soldNights,
            Long adrKrw,
            long revParKrw) {}

    record Forecast(LocalDate day, long bookedRooms, long bookedKrw) {}

    record Slot(
            String reservationNo,
            int roomNo,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            Status status,
            boolean overdue,
            boolean readyDelayed,
            boolean roomProvisional) {}
}
