package com.hotelflow;

import java.util.regex.Pattern;

/** Resolve free-text reservation fields locally. Never put their values in a model prompt. */
record AiBookingQuestion(String input, boolean name, boolean memo) {
    private static final Pattern NAME =
            Pattern.compile(
                    "(?:고객|투숙객|예약자|손님)(?:의)?(?:이름|명|[은는이가]?누구)|누가(?:투숙|묵|예약|있|쓰)|guest_?name",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern MEMO =
            Pattern.compile(
                    "(?:예약|고객|투숙객|손님)?메모|(?:특별|고객|예약|투숙객)?요청사항|special_?request",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern ROOM = Pattern.compile("(?<![0-9])([1-9][0-9]{2,3})호");

    static AiBookingQuestion parse(String input) {
        String q = AiDialogue.compact(input);
        boolean name = NAME.matcher(q).find();
        boolean memo = MEMO.matcher(q).find();
        if (!name && !memo) return null;
        // A field label followed by a value is not a lookup.
        if (q.contains(":") || q.contains("=")) return null;
        return new AiBookingQuestion(q, name, memo);
    }

    String screenedInput() {
        return MEMO.matcher(NAME.matcher(input).replaceAll("예약필드")).replaceAll("예약필드");
    }

    Integer roomNumber() {
        var room = ROOM.matcher(input);
        return room.find() ? Integer.valueOf(room.group(1)) : null;
    }

    boolean latest() {
        return input.matches(".*(?:내예약|내가|최근|방금|마지막|나의예약).*");
    }

    String describe(Hotel.Reservation booking) {
        if (booking == null) return "현재 호텔에서 해당 예약을 찾지 못했습니다.";
        String no = booking.reservationNo();
        String text = no + " 예약";
        if (name) text += "의 투숙객명은 " + display(booking.guestName());
        if (memo) text += (name ? ", " : "의 ") + "예약 메모는 " + display(booking.specialRequest());
        return text + "입니다.";
    }

    private static String display(String value) {
        if (value == null || value.isBlank()) return "미등록";
        if (AiSafety.unsafe(value)) return "보호된 내용(예약 상세에서 확인)";
        return "‘" + value + "’";
    }
}
