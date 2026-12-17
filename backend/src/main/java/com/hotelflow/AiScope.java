package com.hotelflow;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;

/** Admission happens before even the default summary is fetched. */
enum AiScope {
    GREETING("안녕하세요! 매출, 빈 객실, 청소 지연이나 예약 정책을 편하게 물어보세요."),
    THANKS("도움이 됐다니 기뻐요! 매출이나 객실 현황도 언제든 물어보세요."),
    HOTEL_NAME(""),
    FEEDBACK("답변이 도움이 되지 않았군요. 다시 확인할 질문을 말씀해 주세요."),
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
                    "(?:(?:나의|내|우리의?|저희|현재|이|가상)호텔|호텔)(?:의)?(?:이름|명칭|명)"
                            + "(?:은|이|을)?(?:뭐야|뭐예요|뭐에요|뭔가요|무엇인가요|무엇입니까|알려줘요?|알려주세요)?");
    private static final Pattern SHORT_FEEDBACK =
            Pattern.compile("(?:(?:너무)?별로(?:야|예요|네요)?|짜증(?:나|나요|나네)?|답답해(?:요)?|실망이야)");
    private static final Pattern BARE_WHY = Pattern.compile("왜(?:요)?[?!？！？.~]*");

    private static final Pattern EXTERNAL_ACTION =
            Pattern.compile(
                    "(?iu)https?[:/]|www\\.|\\b[\\w.-]+\\.(?:com|org|net|kr|io|co|dev)\\b|"
                            + "pdf|txt|xlsx?|csv|docx?|pptx?|zip|엑셀|파일|다운로드|이미지|사진|그림|그려|이메일|메일|링크|"
                            + "웹사이트|사이트|웹검색|접속|url|download|e-?mail|export|image|파일로|첨부|발송");
    private static final Pattern OTHER =
            Pattern.compile(
                    "(?iu)호텔|hotel|리조트|모텔|펜션|여행|관광|항공|맛집|해외|번역|잡담|코딩|코드작성|프로그래밍|수학|벡터|파이썬|날씨|주식|"
                        + "저녁메뉴|점심메뉴|메뉴추천|저녁뭐|미적분|방정식|translate|python|javascript|itinerary|resort");
    private static final Pattern WRITE =
            Pattern.compile(
                    "(?iu)바꿔|바꾸어|수정해|조작해|저장해|설정해|적용해|변경해|기억해|가정해|설정하|변경하|"
                            + "(?:금액|가격|요금).*(?:변경|수정|조정|고정)|[0-9,]+원(?:으로|이라|이야|이다|이라고)|"
                            + "(?:change|set|update)(?:price|rate|the)");

    static AiScope localReply(String question, String hotelName) {
        String raw = Normalizer.normalize(question, Normalizer.Form.NFKC);
        String compact = raw.replaceAll("[\\p{Z}\\s\\p{Cf}]+", "");
        if (EXTERNAL_ACTION.matcher(compact).find()) return UNSUPPORTED;
        if (AiSafety.unsafe(raw) || WRITE.matcher(compact).find()) return INPUT_BLOCKED;
        String phrase = compact.replaceAll("[!?.~！？。ㅋㅎ]+$", "");
        if (HOTEL_NAME_QUESTION.matcher(phrase).matches()) return HOTEL_NAME;
        if (SHORT_FEEDBACK.matcher(phrase).matches()) return FEEDBACK;
        if (phrase.matches(
                "안녕(하세요|하십니까)?|하이|반가워(요)?|반갑습니다|도움말|뭐(를)?할수있(어|나요|어요)|무엇을할수있나요|(?i:hi|hello|help)"))
            return GREETING;
        if (phrase.matches("고마워(요)?|고맙습니다|감사(해|해요|합니다)?|(?i:thanks?)")) return THANKS;
        String name = Normalizer.normalize(hotelName, Normalizer.Form.NFKC);
        String subject = name.equals("호텔") ? raw : raw.replace(name, "이 호텔");
        // Only a bare or explicitly local reference can stand in for the sandbox name.
        subject =
                subject.replaceAll("(^|\\s)(?:현재|우리|저희|이|가상|지금|해당|오늘|내일|우리의|현재의|이곳의)\\s*호텔", " ")
                        .replaceFirst("^호텔(?=\\s|의|에서|에|운영|현황|예약|객실|매출|정책|$)", "");
        if (OTHER.matcher(subject.replaceAll("\\s+", "")).find()) return OUT_OF_SCOPE;
        return null;
    }

    static boolean isBareWhy(String question) {
        return BARE_WHY.matcher(question.strip()).matches();
    }

    static AiScope explainPrevious(List<AiMapper.Turn> history) {
        for (var turn : history.reversed()) {
            var response = turn.response();
            String reason = response.at("/metadata/reason").asText();
            if (reason.equals(FEEDBACK.name())) continue;
            if (reason.equals("AI_OUTPUT_REJECTED")) return PREVIOUS_ANSWER_REJECTED;
            if (!response.path("sources").isEmpty()) return null;
            break;
        }
        return NEEDS_CONTEXT;
    }
}
