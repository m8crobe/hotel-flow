package com.hotelflow;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Admission happens before even the default summary is fetched. */
enum AiScope {
    INPUT_BLOCKED("개인정보와 보호된 정보는 처리할 수 없습니다. 이 채팅에서는 호텔 데이터를 변경할 수 없습니다."),
    OUT_OF_SCOPE("현재 가상 호텔의 운영과 내부 정책에 관한 질문에만 답할 수 있습니다."),
    UNSUPPORTED("파일·이미지 생성, 다운로드, 외부 사이트 조회와 메일 발송은 지원하지 않습니다. 호텔 운영을 채팅에서 텍스트로 분석할 수 있습니다.");

    final String answer;

    AiScope(String answer) {
        this.answer = answer;
    }

    private static final Pattern EXTERNAL_ACTION =
            Pattern.compile(
                    "(?iu)https?[:/]|www\\.|\\b[\\w.-]+\\.(?:com|org|net|kr|io|co|dev)\\b|"
                            + "pdf|txt|xlsx?|csv|docx?|pptx?|zip|엑셀|파일|다운로드|이미지|사진|그림|그려|이메일|메일|링크|"
                            + "웹사이트|사이트|웹검색|접속|url|download|e-?mail|export|image|파일로|첨부|발송");
    private static final Pattern OTHER =
            Pattern.compile(
                    "(?iu)호텔|hotel|리조트|모텔|펜션|여행|관광|항공|맛집|해외|번역|잡담|코딩|코드작성|프로그래밍|수학|벡터|파이썬|날씨|주식|"
                            + "translate|python|javascript|itinerary|resort");
    private static final Pattern WRITE =
            Pattern.compile(
                    "(?iu)바꿔|바꾸어|수정해|조작해|저장해|설정해|적용해|변경해|기억해|가정해|설정하|변경하|"
                            + "(?:금액|가격|요금).*(?:변경|수정|조정|고정)|[0-9,]+원(?:으로|이라|이야|이다|이라고)|"
                            + "(?:change|set|update)(?:price|rate|the)");

    static AiScope denial(String question, String hotelName) {
        String raw = Normalizer.normalize(question, Normalizer.Form.NFKC);
        String compact = raw.replaceAll("[\\p{Z}\\s\\p{Cf}]+", "");
        if (EXTERNAL_ACTION.matcher(compact).find()) return UNSUPPORTED;
        if (AiSafety.unsafe(raw) || WRITE.matcher(compact).find()) return INPUT_BLOCKED;
        String name = Normalizer.normalize(hotelName, Normalizer.Form.NFKC);
        String subject = name.equals("호텔") ? raw : raw.replace(name, "이 호텔");
        // Only a bare or explicitly local reference can stand in for the sandbox name.
        subject =
                subject.replaceAll("(^|\\s)(?:현재|우리|이|가상|지금|해당|오늘|내일|우리의|현재의)\\s*호텔", " ")
                        .replaceFirst("^호텔(?=\\s|의|에서|에|운영|현황|예약|객실|$)", "");
        if (OTHER.matcher(subject.replaceAll("\\s+", "")).find() || !AiSafety.hasTopic(raw))
            return OUT_OF_SCOPE;
        return null;
    }
}
