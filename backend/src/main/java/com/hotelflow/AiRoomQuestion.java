package com.hotelflow;

import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

/** A single room question, independent of provider, spelling and available stock. */
record AiRoomQuestion(
        String text,
        String productName,
        Sort sort,
        boolean firstDate,
        boolean availableOnly,
        Condition condition) {
    enum Sort {
        ALL,
        HIGHEST,
        LOWEST
    }

    enum Condition {
        CLEAN("청소 완료", "청소(?:가)?(?:완료|끝|다된)|청소된|깨끗한"),
        CLEANING("청소 중", "청소(?:진행)?중"),
        DIRTY("청소 필요", "미청소|청소(?:가)?(?:필요|안된)|더러운"),
        FAULT("시설 고장", "고장|시설이상|수리중"),
        STOPPED("판매 중지", "판매(?:중지|중단|정지)");

        final String label;
        final Pattern words;

        Condition(String label, String words) {
            this.label = label;
            this.words = Pattern.compile(words);
        }

        boolean matches(Hotel.Room room) {
            return switch (this) {
                case CLEAN, CLEANING, DIRTY -> room.cleaningStatus().equals(name());
                case FAULT -> room.facilityStatus().equals("OUT_OF_ORDER");
                case STOPPED -> room.saleStatus().equals("STOPPED");
            };
        }
    }

    private static final Pattern PRODUCT =
            Pattern.compile("프레지덴셜(?:스위트)?|(?:스탠다드|디럭스)(?:더블|트윈)?|패밀리(?:룸)?|스위트|더블|트윈");
    private static final Pattern HIGHEST =
            Pattern.compile("최고(?:급|가|좋은)|최상급|최상위|(?:제일|가장)(?:비싼|비싸|좋은|좋아|고급|가격이높은|등급이높은)");
    private static final Pattern LOWEST = Pattern.compile("최저가|(?:제일|가장)(?:싼|저렴|저가)");
    private static final Pattern PRICE = Pattern.compile("요금|금액|가격|얼마|숙박비");
    private static final Pattern WHEN = Pattern.compile("언제|가장빠른|다음빈|첫(?:입실|예약)가능");
    static final Pattern DATE =
            Pattern.compile(
                    "(?<![0-9])(?:(\\d{4})[년-]\\s*)?(\\d{1,2})[월-]\\s*(\\d{1,2})(?:일|(?!\\d))");
    private static final Pattern PEOPLE = Pattern.compile("(\\d+)\\s*(?:인|명)");
    private static final Pattern NIGHTS = Pattern.compile("(\\d+)\\s*박");

    // These words add no further constraints after extracting the structured fields.
    private static final Pattern FILLERS =
            Pattern.compile(
                    "예약가능한|예약가능|상관없이|저희호텔|우리호텔|현재호텔|숙박|입실|현재|지금|오늘|내일|모레|아니"
                            + "|빈객실|빈방|객실|호실|남은|남아있는|잔여|수량|실제|기준|몇개|몇실"
                            + "|어떻게돼|알려주세요|알려줘요?|보여줘|비어요?|비나요|비는|남았어|가능해|뭐야|인가요|예요|에요|이야|냐고"
                            + "|거|중|방|룸|은|는|이|을|가|과|야|지|해|에|,");

    static AiRoomQuestion parse(String input, List<AiMapper.Turn> history) {
        String q =
                AiDialogue.compact(input)
                        .toLowerCase(Locale.ROOT)
                        .replace("standard", "스탠다드")
                        .replace("스탠더드", "스탠다드")
                        .replace("프레지덴샬", "프레지덴셜")
                        .replace("스위트룸", "스위트");
        var product = PRODUCT.matcher(q);
        String name = product.find() ? product.group() : "";
        if (product.find() || (HIGHEST.matcher(q).find() && LOWEST.matcher(q).find())) return null;
        String rest = PRODUCT.matcher(q).replaceFirst("");
        for (Condition state : Condition.values()) {
            if (!state.words.matcher(rest).find()) continue;
            var request = state.words.matcher(rest).replaceFirst("");
            if (!request.matches(
                    "(?:현재|지금|오늘)?(?:된|인|난|한|중인)?(?:객실|방|호실)(?:은|는|이|을|들|목록|몇실|몇개|어디|어느|있어|뭐야|야|알려줘|보여줘)*"))
                return null;
            return new AiRoomQuestion(input, name, Sort.ALL, false, false, state);
        }

        boolean when =
                WHEN.matcher(q).find() && q.matches(".*(?:비어|빈|비는|비나|예약|가능|자리|남아|나와|입실|비워).*");
        boolean follow =
                q.matches(
                        "(?:그럼|그|아니)?(?:그방|그객실)?(?:얼마(?:야|냐고)?|가격은|요금은|진짜|맞아|(?:한글|한국어)로(?:알려줘야지|해줘|알려줘|다시|보여줘)?|다시알려줘)");
        Sort sort =
                HIGHEST.matcher(q).find()
                        ? Sort.HIGHEST
                        : LOWEST.matcher(q).find() ? Sort.LOWEST : Sort.ALL;
        if (name.isEmpty() && sort == Sort.ALL && !history.isEmpty() && (follow || when)) {
            var previous = previousStay(history.getLast(), input, follow);
            if (previous != null && (follow || q.matches("(?:그방|그객실)?언제(?:비어|비나요|예약가능해)")))
                return previous;
        }

        // Only answer directly if every condition is accounted for. Leave anything
        // more expressive (negation, comparisons, budgets, etc.) for tool calling.
        boolean price = PRICE.matcher(q).find();
        if (sort == Sort.ALL && !price && !when && !q.matches(".*(?:남았|잔여|몇실|몇개|예약가능).*"))
            return null;
        if (sort == Sort.ALL
                && name.isEmpty()
                && !DATE.matcher(input).find()
                && !q.matches(".*(?:객실|숙박|방|룸|호실|요금).*")) return null;

        rest = DATE.matcher(rest).replaceFirst("");
        rest = PEOPLE.matcher(rest).replaceFirst("");
        rest = NIGHTS.matcher(rest).replaceFirst("");
        rest = HIGHEST.matcher(rest).replaceFirst("");
        rest = LOWEST.matcher(rest).replaceFirst("");
        rest = PRICE.matcher(rest).replaceFirst("");
        rest = WHEN.matcher(rest).replaceFirst("");
        if (!FILLERS.matcher(rest).replaceAll("").isEmpty()) return null;
        boolean availableOnly =
                !when && q.matches(".*(?:예약가능한|남은|남아있는|빈방|빈객실|가능한|가용).*") && !q.contains("상관없");
        return new AiRoomQuestion(input, name, sort, when, availableOnly, null);
    }

    private static AiRoomQuestion previousStay(AiMapper.Turn turn, String input, boolean repeat) {
        for (var source : turn.response().path("sources")) {
            var rows = source.path("data");
            if (!rows.isArray() || rows.isEmpty() || !rows.get(0).has("priceKrw")) continue;
            var row = rows.get(0);
            String name = rows.size() == 1 ? AiDialogue.compact(row.path("name").asText()) : "";
            if (name.isEmpty()) {
                var product = PRODUCT.matcher(AiDialogue.compact(turn.question()));
                if (product.find()) name = product.group();
            }
            String date = row.path("arrival").asText("");
            if (date.isBlank()) {
                var oldDate = DATE.matcher(source.path("section").asText());
                if (oldDate.find()) date = oldDate.group();
            }
            String conditions =
                    (repeat ? date : input)
                            + " "
                            + row.path("guestCount").asInt(2)
                            + "인 "
                            + row.path("nights").asInt(1)
                            + "박";
            return new AiRoomQuestion(conditions, name, Sort.ALL, !repeat, false, null);
        }
        return null;
    }

    // A value judgement belongs to the model. Price order is only the offline approximation.
    boolean factual() {
        return sort != Sort.HIGHEST || AiDialogue.compact(text).matches(".*(?:비싼|비싸|최고가|가격이높은).*");
    }

    boolean showStock() {
        return AiDialogue.compact(text).matches(".*(?:몇실|몇개|잔여|수량|남았|예약가능).*");
    }

    boolean includes(Hotel.Product product) {
        return AiDialogue.compact(product.name()).contains(productName);
    }

    record Stay(LocalDate arrival, int guests, int nights, boolean rolledYear) {
        LocalDate departure() {
            return arrival.plusDays(nights);
        }
    }

    static Optional<Stay> stay(String text, LocalDate today) {
        try {
            var people = PEOPLE.matcher(text);
            var nights = NIGHTS.matcher(text);
            int guests = people.find() ? Integer.parseInt(people.group(1)) : 2;
            int length = nights.find() ? Integer.parseInt(nights.group(1)) : 1;
            if (guests < 1
                    || guests > 4
                    || length < 1
                    || length > 31
                    || people.find()
                    || nights.find()) return Optional.empty();
            var date = DATE.matcher(text);
            boolean rolled = false;
            LocalDate start = today;
            if (date.find()) {
                int year =
                        date.group(1) == null ? today.getYear() : Integer.parseInt(date.group(1));
                start =
                        LocalDate.of(
                                year,
                                Integer.parseInt(date.group(2)),
                                Integer.parseInt(date.group(3)));
                rolled = date.group(1) == null && start.isBefore(today);
                if (rolled) start = start.plusYears(1);
                if (date.find()) return Optional.empty();
            } else if (text.contains("모레")) start = today.plusDays(2);
            else if (text.contains("내일") && !text.contains("현재")) start = today.plusDays(1);
            if (start.isBefore(today) || start.isAfter(today.plusYears(1))) return Optional.empty();
            return Optional.of(new Stay(start, guests, length, rolled));
        } catch (DateTimeException | NumberFormatException invalid) {
            return Optional.empty();
        }
    }
}
