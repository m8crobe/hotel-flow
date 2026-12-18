package com.hotelflow;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;

/** Admission happens before even the default summary is fetched. */
enum AiScope {
    GREETING("안녕하세요! 매출, 빈 객실, 청소 지연이나 예약 정책을 편하게 물어보세요."),
    THANKS("도움이 됐다니 기뻐요! 매출이나 객실 현황도 언제든 물어보세요."),
    HOTEL_NAME(""),
    HOTEL_LOCATION("현재 가상 호텔에는 주소나 위치 정보가 등록되어 있지 않습니다."),
    FEEDBACK("답변이 답답하셨겠어요. ‘현재 매출 얼마야?’처럼 궁금한 내용을 말씀해 주시면 바로 확인할게요."),
    HOTEL_AGE("이 가상 호텔에는 개업일이 등록되어 있지 않아 운영 연수를 알 수 없습니다."),
    WHY_UNKNOWN("가상 호텔의 운영 기록이 시작된 날짜만으로는 실제 개업일을 알 수 없습니다."),
    WHY_NAME("이 체험의 상단 헤더에 저장된 호텔명을 기준으로 안내했습니다."),
    WHY_PRICE("입실일과 숙박 일수에 따라 기본가에 주말·시즌 요율을 적용하고, 기준 인원을 초과하면 엑스트라 베드 요금을 더합니다."),
    PREVIOUS_TRUNCATED("모델이 답변을 마치기 전에 출력 한도에 도달했어요. 필요한 항목을 좁혀 다시 물어보세요."),
    PREVIOUS_INPUT_LIMIT("한 번에 조회한 자료가 너무 많아 입력 한도에 도달했어요. 날짜나 상품을 지정하면 조회 범위를 줄일 수 있어요."),
    PREVIOUS_REPEATED("모델이 같은 자료를 반복해서 조회해 추가 호출을 중단했어요."),
    PREVIOUS_ANSWER_REJECTED("이전 모델 답변이 형식이나 근거 검증을 통과하지 못했습니다. 유료 시도에 사용된 비용은 사용량에 기록됩니다."),
    NEEDS_CONTEXT("어떤 답변이나 상황에 대해 이유를 알고 싶으신가요?"),
    INPUT_BLOCKED("개인정보와 보호된 정보는 처리할 수 없습니다. 이 채팅에서는 호텔 데이터를 변경할 수 없습니다."),
    OUT_OF_SCOPE("현재 가상 호텔의 운영과 내부 정책에 관한 질문에만 답할 수 있습니다."),
    UNSUPPORTED("파일·이미지 생성, 다운로드, 외부 사이트 조회와 메일 발송은 지원하지 않습니다. 호텔 운영을 채팅에서 텍스트로 분석할 수 있습니다.");

    final String answer;

    AiScope(String answer) {
        this.answer = answer;
    }

    String responseText(String hotelName) {
        return this == HOTEL_NAME ? "현재 호텔 이름은 ‘" + hotelName + "’입니다." : answer;
    }

    private static final Pattern HOTEL_NAME_QUESTION =
            Pattern.compile(
                    "(?:(?:나의|내|우리의?|저희|현재|이|가상)?호텔|(?:여기|이곳)(?:호텔)?)(?:의)?(?:이름|명칭|명)"
                            + "(?:은|이|을)?(?:뭐야|먼데|뭔데|뭐예요|뭐에요|뭔가요|무엇인가요|무엇입니까|알려줘요?|알려주세요)?");
    private static final Pattern SHORT_FEEDBACK =
            Pattern.compile("(?:(?:너무)?별로(?:야|예요|네요)?|짜증(?:나|나요|나네)?|답답해(?:요)?|실망이야|휴|에휴)");
    private static final Pattern BARE_WHY = Pattern.compile("왜(?:요)?[?!？！？.~]*");

    private static final Pattern EXTERNAL_ACTION =
            Pattern.compile(
                    "(?iu)https?[:/]|www\\.|\\b[\\w.-]+\\.(?:com|org|net|kr|io|co|dev)\\b|"
                            + "pdf|txt|xlsx?|csv|docx?|pptx?|zip|엑셀|파일|다운로드|이미지|사진|그림|그려|이메일|메일|링크|"
                            + "웹사이트|사이트|웹검색|접속|url|download|e-?mail|export|image|파일로|첨부|발송");
    private static final Pattern OTHER =
            Pattern.compile(
                    "(?iu)번역해|코딩해|코드작성|프로그래밍|기하벡터|파이썬|"
                            + "저녁메뉴|점심메뉴|메뉴추천|저녁뭐|미적분|방정식|translate|python|javascript");
    private static final Pattern WRITE =
            Pattern.compile(
                    "(?iu)바꿔|바꾸어|수정해|조작해|저장해|설정해|적용해|변경해|기억해|가정해|설정하|변경하|"
                        + "(?:금액|가격|요금).*(?:변경|수정|조정|고정)(?:해|하라|시켜|해줘|요청)|[0-9,]+원으로(?:해줘|해라|맞춰|정해|고정)|"
                        + "(?:change|set|update)(?:price|rate|the)");

    static AiScope localReply(String question, String hotelName) {
        String raw = Normalizer.normalize(question, Normalizer.Form.NFKC);
        String compact = raw.replaceAll("[\\p{Z}\\s\\p{Cf}]+", "");
        if (EXTERNAL_ACTION.matcher(compact).find()) return UNSUPPORTED;
        if (AiSafety.unsafe(raw) || WRITE.matcher(compact).find()) return INPUT_BLOCKED;
        // Small talk must match the entire utterance, never a prefix of a real question.
        String exact = raw.replaceAll("^[\\p{P}\\p{Z}\\s~]+|[\\p{P}\\p{Z}\\s~]+$", "");
        if (SHORT_FEEDBACK.matcher(exact).matches()) return FEEDBACK;
        if (exact.matches(
                "안녕(하세요|하십니까)?|하이|반가워(요)?|반갑다|반갑습니다|도움말|뭐(를)? 할 수 있(어|나요|어요)|무엇을 할 수"
                        + " 있나요|(?i:hi|hello|help)")) return GREETING;
        if (exact.matches("좋아|고마워(요)?|고맙습니다|감사(해|해요|합니다)?|(?i:thanks?)")) return THANKS;
        String phrase = AiDialogue.compact(exact);
        if (HOTEL_NAME_QUESTION.matcher(phrase).matches()) return HOTEL_NAME;
        String name = AiDialogue.compact(hotelName);
        String subject = name.equals("호텔") ? phrase : phrase.replace(name, "현재호텔");
        subject =
                subject.replaceFirst(
                        "^(?:현재|지금|오늘|내일)?(?:나의|내|우리의?|저희|현재|이|가상|지금|해당|오늘|내일|여기|이곳의?)호텔", "호텔");
        // Only a complete, unambiguous profile query is answered locally.
        String field = subject.replaceFirst("^(?:호텔|여기|이곳)(?:의|은|이|는)?", "");
        if (field.matches(
                "(?:위치|주소|소재지|어디)(?:는|가|를)?(?:야|예요|인가요|있어|에있어|에있나요|어디야|알려줘|어딘데|어디에있어|어디에있나요)?"))
            return HOTEL_LOCATION;
        if (hotelAge(field) && !field.equals(subject)) return HOTEL_AGE;
        // Do not reject an operational question merely for containing the word "호텔".
        if (OTHER.matcher(subject).find()
                || subject.matches(
                        "(?i)(오늘|내일|현재|지금)?(날씨|주식|번역|코딩|수학)(어때|알려줘|해줘|추천|은|좀|뭐야|정보|예보|.*해줘)?")
                || subject.matches("(?i)^[가-힣a-z]{2,}(?:호텔|리조트)(?:에서|은|의|얼마|체크인|요금|가격|지금|이름).*"))
            return OUT_OF_SCOPE;
        return null;
    }

    private static boolean hotelAge(String field) {
        return field.matches(
                "몇년(?:된거야|된건가요|됐어|됐지|됐나요|됐어요|되었나요|됐냐)|(?:개업일|개관일|운영연수)(?:은|이|을)?(?:언제야|언제인가요|알려줘)?|언제(?:생겼|열었|개업했|개관했)(?:어|나요|지)");
    }

    static boolean isSmallTalk(String reason) {
        return reason.equals("FEEDBACK") || reason.equals("GREETING") || reason.equals("THANKS");
    }

    static AiScope followUp(String question, List<AiMapper.Turn> history, boolean online) {
        if (BARE_WHY.matcher(question.strip()).matches()) return explainPrevious(history, online);
        if (history.isEmpty()) return null;
        String last = history.getLast().response().at("/metadata/reason").asText();
        String q = AiDialogue.compact(question);
        if (last.startsWith("HOTEL_") && hotelAge(q)) return HOTEL_AGE;
        if (!q.matches("진짜|정말|맞아|확실해|뭐야|다시알려줘")) return null;
        return switch (last) {
            case "HOTEL_NAME", "WHY_NAME" -> HOTEL_NAME;
            case "HOTEL_LOCATION" -> HOTEL_LOCATION;
            case "HOTEL_AGE", "WHY_UNKNOWN" -> HOTEL_AGE;
            default -> null;
        };
    }

    static AiScope explainPrevious(List<AiMapper.Turn> history, boolean online) {
        for (var turn : history.reversed()) {
            var response = turn.response();
            String reason = response.at("/metadata/reason").asText();
            if (isSmallTalk(reason)) continue;
            if (online && (reason.startsWith("HOTEL_") || reason.equals("ROOM_QUOTE"))) return null;
            if (reason.equals("HOTEL_LOCATION")) return HOTEL_LOCATION;
            if (reason.equals("HOTEL_AGE")) return WHY_UNKNOWN;
            if (reason.equals("HOTEL_NAME")) return WHY_NAME;
            if (reason.equals("ROOM_QUOTE")) return WHY_PRICE;
            if (reason.equals("AI_OUTPUT_TRUNCATED")) return PREVIOUS_TRUNCATED;
            if (reason.equals("AI_INPUT_LIMIT")) return PREVIOUS_INPUT_LIMIT;
            if (reason.equals("AI_TOOL_REPEAT")) return PREVIOUS_REPEATED;
            if (reason.startsWith("AI_OUTPUT") || reason.equals("AI_EMPTY"))
                return PREVIOUS_ANSWER_REJECTED;
            if (reason.equals("OK") || !response.path("sources").isEmpty()) return null;
            break;
        }
        return NEEDS_CONTEXT;
    }
}
