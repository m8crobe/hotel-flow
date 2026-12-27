# 검수 기록

## Caddy 없는 운영 배포 보안 보강

2026-12-27 · N01·N02·N04. 로컬 Java 21, 격리된 PostgreSQL 17(Docker + Testcontainers), 외부 AI 키 미설정 환경에서 검증했다.

| 확인 항목 | 실행 명령 및 결과 |
|---|---|
| 전체 백엔드 회귀 | `backend/`에서 임시 PostgreSQL 17 기동 후 `./mvnw -o -B -Dspring.test.context.cache.maxSize=1 clean verify` 실행(초회 의존성 캐시는 `MVNW_REPOURL` 및 공식 GCS Maven Central 미러 사용, 최종 실행은 완전 오프라인 `-o`). **181건 통과, 실패·오류·건너뜀 0건**(기존 176건 + 신규 보안 테스트 5건, Flyway V1~V14 적용 확인). |
| `ProdSecurityUnitTests` (2건) | `TrustedProxyValidator`가 `(?!)`, `\Q172.30.67.2\E`, `^10\.\d{1,3}\.\d{1,3}\.\d{1,3}$`, `^127\.0\.0\.1$`은 허용하고 `.*`, `.+`, 공인 IP 포함 패턴(`IllegalStateException`), 잘못된 정규식(`IllegalArgumentException`)을 거부함을 확인. `AdminIpAllowlist`가 IPv4/CIDR, IPv6/CIDR, IPv4-mapped IPv6(`::ffff:203.0.113.10`)를 일치 판정하고 호스트명(`example.com`)·비정상 IPv6(`dead:beef`)·범위 초과 프리픽스(`/33`)를 거부함을 확인. |
| `ProdSecurityIntegrationTest` (2건) | 실제 `prod` 프로필 + `TRUSTED_PROXY_REGEX=^127\.0\.0\.1$` + 유효 `OPS_ADMIN_KEY` 상태에서 Caddy 없이 HTTP 호출 검증. `GET /api/ops-admin/ai/status`·`POST /api/ops-admin/ai/stop` 모두 **404** 및 `Cache-Control: no-store`; `/v3/api-docs`·`/swagger-ui/index.html`·`/swagger-ui.html`·`/actuator/env` 모두 **403**; `GET /actuator/health`(`X-Forwarded-Proto: https`) **200** `{"status":"UP"}` 및 `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Permissions-Policy: camera=(), microphone=(), geolocation=()`, `Content-Security-Policy`, `Strict-Transport-Security` 헤더 확인; `POST /api/sandboxes`에서 위조된 좌측 `X-Forwarded-For` 접두사(`1.2.3.4, 203.0.113.77` 등)를 무시하고 실제 클라이언트 IP 기준 2회 **200** 후 3회째 **429**(`Retry-After: 60`), 타 클라이언트 IP(`203.0.113.78`) **200** 확인. |
| `ProdOpsAdminAllowlistIntegrationTest` (1건) | `prod` 프로필 + `OPS_ADMIN_ENABLED=true` + `OPS_ADMIN_ALLOWED_IPS=203.0.113.10/32`에서 허용 외 IP(`203.0.113.10, 203.0.113.99`) **403** 및 `hotel.ai_security_audit_log`에 `ADMIN_IP_DENIED` 1건 기록 확인; 허용 IP(`198.51.100.5, 203.0.113.10`) **200** + `Cache-Control: no-store` + CORS 헤더 미포함 확인. |
| 프런트엔드 및 설정 구문 | `frontend/`에서 `npm ci`, `npm audit --omit=dev`(취약점 0건), `npm run build`(TypeScript 검사 + Vite 프로덕션 빌드) 통과. `ruby -ryaml`로 `render.yaml` 구문 검증 통과. |

**미검증 범위** · 외부 Render/Neon/EC2 실제 배포, 외부 Gemini 실호출(`live-ai`), 운영 서버의 실제 리버스 프록시 IP 대역 대조는 이번 작업에서 수행하지 않았다.

## 긴 시간 이동 중 연결 유지

2026-12-19 · F00·F08·N01. 데스크톱에서 가상 9월 3일 13:08 → 10일 09:00 이동은 커밋됐다. 이 트랜잭션의 업무 로그 4,539건 중 예약 12건에서 입실 미준비 거절 906건을 확인했다. 업무 로그 건수는 시뮬레이션 큐의 사건 수와 다르다.

| 확인 항목 | 결과 |
|---|---|
| 격리한 PostgreSQL 17, 자동 진행 끔, 시드 42, 2026-09-03 13:08:21 → 09-10 09:00 | 이동 중 같은 호텔 7건과 다른 호텔 1건을 조회했다. 수정 전에는 행 잠금 대기 4건과 401 응답 4건이 발생했다. 수정 후에는 8건 모두 200으로 직전 시각을 반환했다. 개별 조회 0.02~0.04초, 이동 자체는 13.88초였다. 이동 후 목표 시각 이하 미처리 사건 0건, 다른 호텔 시각 유지. 단일 로컬 측정이다. |
| 별도 DB의 세션 테이블을 잠시 잠가 연결 풀 소진 재현 | 인증 조회가 503을 반환했다. 해제 후 같은 토큰으로 200을 확인했다. |
| `SimulationIntegrationTests` | 잠금 중 커밋 이전 상태·다른 호텔·만료 거절·연속 하트비트와 이동 후 시계 갱신, 최초 60건·커서 우선 재개, 시설 복구 후 재입실과 미복구 시 노쇼 없는 전액 환불을 검증했다. |
| `AiSecurityIntegrationTest.scopedTraceRejectsForeignDataEvenWhenRoomAndNumberCollide` | 같은 호실·예약번호라도 자기 호텔 이력만 조회했다. 다른 호텔 전용 예약 조회·취소 404, AI 추적 결과 0건, 다른 호텔의 SSE 커서 재사용 400을 확인했다. |
| `backend`에서 `./mvnw -Dspring.test.context.cache.maxSize=1 clean verify` | 158건 통과, 실패·오류·건너뜀 0건. 외부 Gemini 호출 제외. |
| `frontend`에서 `npm ci`, `npm run build`, Chromium `tests/workspace.py` | 타입 검사·빌드와 실제 SSE 재접속, 시간 제어, 예약 추적, 만료 토큰 교체 통과. 모의 503 및 일반 401 후 다시 연결해 토큰과 멈춘 시각이 유지됨을 확인했다. |

데스크톱 기존 DB와 브라우저로 재연결해 대화 48건과 1배속 진행을 확인했다. 기존 호텔은 초기화하지 않았다. EC2 검증은 수행하지 않았다.

## Gemini 연결과 후속 대화

2026-12-18 · F09·F10. 데스크톱에서 최근 실패한 두 질문은 각각 유료와 무료 양쪽에 `PROVIDER_ERROR`가 기록됐다. 과거 로그에는 예외 원인이 없어 개별 요청의 실패 지점은 확정할 수 없다. 같은 JDK로 재현했을 때 프록시 없이 주소 해석이 실패했고, 프록시만 설정하면 TLS 인증서 경로 검증에 실패했다. 시스템 인증서 저장소를 지정한 뒤 같은 애플리케이션의 무료 Gemini 생성을 확인했다. 기존 사용량 미확인 선점액은 이번 검증에서 변경하지 않았다.

- 최종 백엔드 소스와 같은 작업 사본에서 외부 키를 비우고 PostgreSQL 17과 `./mvnw -o -Dspring.test.context.cache.maxSize=1 clean verify`를 실행했다. 155건 모두 통과했고 실패·오류·건너뜀은 0건이다. AI 통합 56건과 보안 통합 16건을 포함한다. 보안 시험에서는 모델 요청과 실제 도구 감사 기록을 대조하고, 업무 테이블 쓰기 0건과 별도 세션 이력 유출이 없음을 확인했다.
- 실연동은 별도 가상 호텔과 `FREE_ONLY`에서 진행했다. 점유율의 의미 → 쉬운 설명 → 공실과 즉시 입실의 차이 → 우선 확인할 곳 순서로 질의했다. 첫 실행에서 마지막 요청이 `AI_TOOL_REPEAT`로 끝났다. 수정 후 네 질문 모두 `gemini-3.5-flash-lite`, `FREE`, `OK`로 응답했다. 25실 중 투숙 2실(8%), 즉시 입실 22실, 104호 시설 상태를 안내했다. 입력 토큰은 차례로 2,683 / 2,756 / 2,768 / 15,472개였다. 마지막 질의는 서로 다른 조회 4건을 거쳐 5회 호출했다. 이 측정은 무료 경로의 단일 시드 사례다. 유료 실호출과 EC2 검증은 수행하지 않았다.
- 도구 반복은 SDK 모의 응답으로 별도 재현했다. `repeatedToolIsReadOnceThenAnsweredWithNoToolsWithinTheBudget`에서 조회 성공 1건, 중복 기록 1건, 도구가 없는 마지막 요청과 3회분 정산을 확인했다. `finalAnswerCannotRequestAnotherRead`에서 마지막 응답에 포함된 추가 조회를 차단했다.
- `paidConversationKeepsTheLastReplyWithoutRewritingQuestionsOrLeakingItToFree`와 `previousReplyIsBoundedAndScreenedEvenInsideThePaidProject`가 직전 대화 인용·유료/무료 경계·호텔명과 예약번호 치환·민감정보 제외를 검증한다. `connectionFailureReleasesOnlyUnsentRequestsOnce`가 DNS와 TLS의 중복 정산 방지 및 타임아웃 시 선점 유지를 검사한다.
- 프런트엔드는 깨끗한 작업 사본에서 `npm ci`와 `npm run build`(TypeScript와 Vite)를 통과했다. 최종 API와 키 없는 별도 DB에서 `python3 tests/ai.py`로 Chromium 채팅, 입력 포커스, 모델 선택과 자동 전환, 악성 Markdown, 모바일 화면을 검증했다. 이 브라우저 테스트의 모델 응답은 모의 자료다.

## 모델 연결과 짧은 후속 질문

2026-12-18 · F09·F10. 데스크톱 체험의 이전 15건 중 10건은 모델 사용 불가, 4건은 인사, 1건은 서버 매출 조회였다. 이때 Gemini 호출은 0건이었다. 자동 검증용 프로세스에 빈 키와 전환 기준 0을 지정한 것이 원인이었다.

- `backend/`에서 외부 모델 키를 비우고 `./mvnw -o -Dspring.test.context.cache.maxSize=1 clean verify` 실행 결과 151건 모두 통과했다. AI 통합 52건, AI 보안 16건, 시뮬레이션 11건, 호텔 통합 58건을 포함하며 실패·오류·건너뜀은 0건이다.
- `desktopConversationKeepsMetricWhenOnlyTheDateChanges`에서 인사, 점유율의 뜻과 계산, 가상 시각, 오늘 매출 → 내일 → 어제 → 지난달을 확인했다. 첫 실행에서는 과거 이력이 없는 테스트 호텔에 0원을 기대해 실패했다. 과거 결제 200,000원과 환불 10,000원이 있는 테스트 자료를 사용해 전날 순매출 190,000원을 검증했다.
- `dateFollowUpSurvivesEarlierOfflineRepliesButNotATopicChange`에서 이전 모델 장애 직후의 날짜 질문과 주제 이탈을 확인했다. `freeModelGetsPreviousMetricWithoutReplayingQuestionsOrRevivingOldSales`에서 무료 모델로 전달한 지표와 과거 원문 제외를 확인했다. `missingModelIsNotReportedAsMissingHotelData`에서 키 미설정 시 연결 안내를 검증했다.
- 실제 로컬 HTTP 검증에서 가상 시각 2026-06-18 15시, 시드 42를 사용했다. 오늘 순매출 30,000원 → 내일 미확정 → 어제 1,712,000원 → 지난달 91,401,000원으로 이어졌다. 인사·점유율 설명·계산·가상 시각 포함 8건의 모델 입력 토큰은 모두 0이었다.
- 프런트엔드 복사본에서 `npm ci --prefer-offline --no-audit --no-fund`와 `npm run build`가 통과했다. Chromium에서 `python3 tests/ai.py`로 키가 없는 서버의 기본 조회 표시와 연속 질문, 모의 유료·무료 전환, 전체 채팅과 모바일 레이아웃을 검증했다. 누적 매출 검사는 초기 가상 통계가 포함될 때의 문구도 허용하며 원화 금액을 검사한다.
- 데스크톱에서 기존 대화와 모델 선택 복원을 확인했다. Google 모델 정보 조회에서 유료 Hydrogen과 무료 Flash Lite 모두 HTTP 200과 `generateContent` 지원을 확인했다. 이번 검증에서 사용자 대화를 외부 모델로 재전송하거나 유료 답변 품질·비용을 측정하지 않았다.

## 가상 호텔 정보와 기간 통계

2026-12-18 · F01·F07·F09·N01·N03·N04. 새 테스트에 실제 PostgreSQL 17과 모의 Gemini HTTP 응답을 사용했다. 외부 모델의 실제 답변 품질과 청구 비용은 측정하지 않았다.

| 검증 | 테스트와 확인 항목 |
|---|---|
| 가상 호텔의 미등록 정보 | `virtualProfileKeepsFreeFollowUpsSeparateFromZeroResults`에서 호텔명을 바꾼 뒤 위치·운영 연수·수영장·객실 수·고장 객실을 이어서 조회했다. 무료 모델 요청의 가상 호텔 지침과 이전 주제 코드, 호텔명과 이전 질문 원문 제외, 로컬 조회와 모델 호출 횟수를 확인했다. |
| 연간 통계 정합성 | `seededYearIsIsolatedDeterministicAndDoesNotDuplicateTheLedger`에서 기본 가상 날짜 이전의 집계 362일과 상세 이력 3일, 당일을 조회했다. 일별·월별·누적 금액 일치, 다른 시드·샌드박스 격리, 같은 시드 복원과 이전 통계 삭제를 확인했다. |
| 통계 문맥 | `archivedRevenueAndFollowUpsUseVerifiedDatesAndCurrentSandboxOnly`와 `earlierVirtualDayDoesNotBecomeTodayAtMidnight`에서 월과 날짜가 바뀐 뒤에도 직전 기준일의 취소·환불과 원래 비교 월의 최저일을 조회했다. 보유한 0원과 이력 밖의 미확인 금액을 구별했다. |
| 도구 범위 | `annualSummaryKeepsHighestLowestAndMonthlyTotalsCompact`에서 월별 합계와 일별 극값, 366일 조회, 모의 모델의 원화 답변과 그날 후속 질문을 확인했다. `AiSecurityIntegrationTest`에서 역순 날짜와 367일 요청을 차단했다. |

### 빌드와 로컬 HTTP 검증

- `backend/`에서 외부 키를 비우고 `./mvnw -o -Dspring.test.context.cache.maxSize=1 clean verify`를 실행했다. JUnit 147건 통과, 실패·오류·건너뜀 0건이다. AI 통합 49건, AI 보안 16건, 시뮬레이션 11건, 호텔 통합 57건을 포함한다. PostgreSQL 17에 Flyway V13 적용을 확인했다.
- 데스크톱의 임시 입력 설정과 분리한 프런트엔드 소스 복사본에서 `npm ci --prefer-offline --no-audit --no-fund && npm run build`를 실행했다. TypeScript 검사와 Vite 프로덕션 빌드가 통과했다. 이번 검증에는 브라우저 조작이 포함되지 않았다.
- 새 PostgreSQL 17과 빌드한 Spring Boot JAR에서 자동 진행을 끄고 시드 42, 가상 시각 2026-06-18 15시, 기본 시드 그룹 1개로 검증했다. 같은 세션에서 호텔명을 ‘호텔 짱’으로 수정하고 이름·위치·운영 연수·수영장·객실 수와 통계 5건을 차례로 질문했다. 이름과 25실을 확인했고 나머지 호텔 속성은 등록된 정보가 부족하다고 답했다. 키를 비운 이 실행에서 답변 10건의 입력·출력 토큰과 추정 비용은 모두 0이었다.
- 지난달 최고 매출일은 5월 22일 4,380,000원이었다. ‘그날 취소는?’에 그날 접수된 예약 중 1건, ‘그럼 제일 낮았던 날은?’에 같은 달 20일 1,710,000원으로 답했다. 일별 통계 API로 최고·최저일과 취소 건수를 대조했다. 2023년 3월 17일은 자료가 없다고 답했다.
- 2025-06-18~2026-06-17의 일별 합계와 월별 합계는 순매출 1,110,859,900원으로 일치했다. 공백을 제외한 UTF-8 JSON 기준으로 일별 통계 365행은 91,853바이트, 월별·극값을 담은 연간 근거는 1,975바이트였다. 모델의 토큰 수나 비용 절감률은 별도 측정이 필요하다.
- 첫 `POST /api/sandboxes`가 1,512ms로 1.5초 목표를 넘었다. 상품별로 기간 요금을 한 번에 계산하고 일별 행을 일괄 저장한 뒤 새 서버에서 측정한 4회는 순서대로 1,006·426·341·904ms였다. 로컬 단일 클라이언트 기준이며 배포 환경의 지연 시간은 미확인이다.

## 예약·기간 대화와 Gemini 경로 검증

2026-12-18 · F09·F10·N01·N04. 검증 환경은 로컬 Spring, PostgreSQL 17 Testcontainers, Chromium이다. 운영 서버 로그나 과거 공급자 응답을 재생하지 않았다.

- `backend/`에서 `./mvnw -o -Dspring.test.context.cache.maxSize=1 clean verify` 실행 결과 기본 142건 통과, 실패·오류·건너뜀 0건. 외부 키는 비운 상태다. AI 통합 45건, AI 보안 16건, 라우팅 4건을 포함한다. V12 적용을 확인했다.
- `futureStaySurvivesShortFollowUpsAndModelSwitchWithoutExtraCalls`에서 현재 투숙과 미래 미배정 스위트 예약, 다른 가상 고객의 예약을 함께 만들었다. 모드 변경 뒤 같은 예약의 생성일·입퇴실일과 결제액을 재조회했다. 일정과 실결제액 후속 질문의 외부 송신은 0건이다.
- `reservationSearchFiltersByActorProductStatusAndVirtualDates`에서 주체·상품·기간 필터와 다른 샌드박스의 조회 거부를 확인했다. `selectedBookingCanAnswerWithoutTracingAndFollowUpUsesTheSameBooking`에서 취소 예상액, 처리 이력, 메모, 숙박일을 같은 예약으로 연결했다. 무료 모델의 송신 본문에 예약번호·고객명·메모 표식이 없었다.
- `periodRevenueAndFollowUpUseOnlyTheRequestedDay`에서 다른 날짜의 결제와 분리해 결제 5,127,000원, 환불 114,000원, 순매출 5,013,000원을 확인했다. 모델의 분석 문장에서도 기간 결제·환불액이 정상 표시됐다. `screenOnlySuppliesScopedReferences`에서 선택 호실을 DB로 다시 조회하고 허용하지 않은 화면·형식·역순 기간은 HTTP 400으로 거부했다.
- 모의 공급자에서 설정 불일치는 HTTP 409와 추가 송신 0건, 유료 429 이후 무료 전환은 요청 URI와 응답의 선택 모델·사용 모델·사유로 검증했다. 과거 대화에 보인 서로 다른 유료 ID의 당시 선택 상태는 기록이 없어 원인을 확정할 수 없다.

### 입력창과 운영 화면

- `frontend/`에서 프로젝트용 캐시로 `npm ci --offline` 후 `npm run build`를 실행했다. TypeScript와 Vite 프로덕션 빌드가 통과했다.
- 키를 비운 서버로 `python3 tests/ai.py`를 실행했다. 작업 환경의 전환 기준 0에서는 유료 모델 선택이 비활성화됐다. 테스트 전용 프로세스에 기본 기준 8을 지정한 뒤 Neon → 무료 → 새로고침 → 자동 모드에서 같은 Neon 선택을 복원했다. 외부 호출 없이 실제 서버의 설정을 검증했다. 모의 응답으로 429 전환 사유·모델명, 호실과 통계 기간 전송, 선택 해제 및 입력 포커스를 확인했다.
- 같은 서버에서 `tests/ax.py`, `tests/statistics.py`, `tests/guest.py`, `tests/workspace.py`도 Chromium으로 실행해 통과했다. 마지막 스크립트 실행 중 PostgreSQL 연결 5개가 사용 중인 상태에서 대기 시간 1.5초를 넘겼다. 서버 로그에서 세션 인증과 자동 진행 조회 실패, SSE 연결 종료를 확인했다. 새 PostgreSQL과 서버에서 동일한 풀 크기로 `workspace.py`만 재실행했을 때는 같은 문제가 재현되지 않았다. 여러 세션이 활성화될 때의 연결 대기는 추가 부하 검증 대상이다.

### 실제 Gemini 호출

`AiLiveSmokeTest`를 기본 검증과 분리해 각각 합성 호텔의 내일 2인 객실 가용성을 질문했다. 유료 테스트 1회당 앱 추정 한도는 $0.10이다. 성공 판정에는 Google 응답의 모델 버전 확인, `getTomorrowCapacityCheck` 감사 기록, 비용 정산과 이력 저장을 포함했다.

| 실행 | 요청과 관측 결과 |
|---|---|
| 무료 전용 | 요청과 응답 버전 모두 `gemini-3.5-flash-lite`. 통과, 앱 추정 $0 |
| 유료 전용 첫 실행 | Neon 두 번째 호출에서 `MAX_TOKENS`, 입력 3,555, 본문 0, 추론 1,024, 재시도 0. 답변이 없어 테스트 실패 |
| 유료 전용 재검증 | Neon에 추론 수준 LOW 적용, 내일 1박 가용성 도구 지침 정리 후 같은 질문으로 통과. 요청과 응답 버전 모두 `gemini-4-neon`. 앱 정산 $0.027723, 남은 선점액 $0 |

재검증 금액은 성공한 질문 한 건의 앱 추정치다. 첫 실행도 유료 요청을 보냈으며 두 실행의 총액과 실제 청구액은 확인하지 않았다. 모든 질문의 출력 잘림 해소나 나머지 모델의 이용 가능 여부는 이 결과로 보장하지 않는다.

## AI 안내와 대화 진단

2026-12-18 · F09·F10 · 로컬 PostgreSQL 17과 키 없는 서버에서 검증했다. Gemini 유료·무료 상태는 브라우저에서 모의했다. 외부 호출과 EC2 배포는 수행하지 않았다.

- 백엔드 `./mvnw -o -Dspring.test.context.cache.maxSize=1 clean verify` 137건 통과, 실패·오류·건너뜀 0건. 프런트엔드 `npm ci --offline`과 `npm run build` 통과.
- Chromium에서 `python3 tests/ai.py`와 `python3 tests/ax.py` 통과. 유료 우선·유료 전용은 짧은 개인정보 안내, 무료 전용·무료 우선·예산 잠금에 따른 전환은 무료 안내, 규칙 모드는 전송 안내 없음으로 확인했다. 전체 채팅, 플로팅 바, 접힌 상태의 AX 비교에서 전환과 복귀를 검사했다.

### 답변 품질 진단과 미해결 항목

첨부 기록의 21개 답변 중 4개에서 규칙 기반 폴백이 표시됐다. 출력 한도 1건, 입력 한도 1건, 중복 조회 2건이다. 서버의 실제 요청별 도구 인자나 원본 모델 답변은 확인하지 않았다. 아래는 현재 코드의 동작이며 이번 웹 변경으로 해결되지 않는다.

- 예약 처리 이력에는 업무 시각만 있고 입퇴실 일정이 없다. `AiMapper.stays`는 특정 날짜와 겹치는 예약·투숙을 조회한다. 현재 투숙 중인 객실과 미래 예약이 공존할 때 오늘 조회만으로는 미래 일정을 알 수 없다. 합성 이력으로 `AiDialogue.focus`를 실행하면 처리 이력 도구명만 남고 예약번호가 이어지지 않았다. 서버가 대화 중 선택한 예약을 같은 샌드박스에서 다시 찾아 예약 생성일과 숙박일을 구분할 필요가 있다.
- 합성 기간 통계만으로 `AiSafety.grounded`를 실행했다. 순매출은 남았지만 `periodGrossRevenueKrw`와 `periodRefundKrw`는 검증 대상 필드 목록에 없어 두 금액이 가려졌다. 같은 값이 다른 근거 필드에 있으면 결과가 달라질 수 있다. 날짜를 지정한 통계는 후속 질문에도 집계 범위를 보존할 필요가 있다.
- `AiScope`를 직접 실행해 지시어로만 호텔을 지칭하면 호텔명 직접 응답을 건너뛰고, 지시어가 호텔명 앞에 붙은 구어체는 외부 호텔 질문으로 분류되는 사례를 재현했다. 출력 한도에 걸린 뒤 이유를 물으면 검증 실패라는 공통 문구를 반환하는 것도 확인했다.
- 도구 결과가 쌓일 때마다 근거와 도구 정의를 포함해 다음 호출의 입력 크기를 계산한다. 입력 제한은 한 번의 요청에 대한 보수적 바이트 추정치이고, 화면의 토큰은 여러 호출의 합이다. 일정과 금액을 좁혀 읽는 조회와 실패 코드별 설명을 우선 검증한다.

## 호텔 전체 대화와 입력 포커스

2026-12-17 · F09·F10·N04 · PostgreSQL 17과 로컬 Gemini HTTP 응답, 모의 ChatModel을 사용했다. 외부 모델의 자연어 판단 품질이나 실제 청구를 검증하지 않았다. EC2 배포는 실행하지 않았다.

| 검사 | 결과 |
|---|---|
| 백엔드 | Java 21에서 `./mvnw -o -Dspring.test.context.cache.maxSize=1 clean verify` 성공. 137건 통과, 실패·오류·건너뜀 0건. AI 통합 40건, 보안 16건, 라우팅 4건 포함 |
| 호텔 전체와 후속 질문 | `wholeHotelIsDefaultScopeAndViewsAreReadOnly`에서 사용자가 만든 101호 예약과 가상 고객이 투숙 중인 102호를 생성했다. 최근 예약의 기본 범위와 본인 한정, 6개 조회 종류, 다른 호텔과 분리, 예약·결제 자료 조합과 후속 질문의 호실 단서를 확인했다. 모의 모델이 요청한 도구와 실제 전달된 자료를 대조했다 |
| 자연어 응답 | `subjectiveQuestionKeepsTheModelsJudgmentAndCanAskForClarification`과 `availabilityToolDoesNotReplaceAValidAnalysisWithInventoryTotals`에서 모의 모델의 판단 기준 질문과 요금 순위 답변을 유지했다. 실제 Gemini가 같은 질문에 같은 답을 한다는 뜻은 아니다 |
| 무료 전송 | `freeModelReceivesNovelQuestionsAndCanCombineReadOnlyRoomData`에서 400,000원 예산 질문과 3층·청소 완료·시설 고장 제외 문장을 확인했다. `freeDoesNotTransmitPrivateQuestionsOrUnknownReservationReferences`의 연락처·예약 메모·고객명 필드·미등록 예약번호 등 10가지 입력은 모델 송신 0건이다. 무료 자동 전환 때 현재 질문과 빈 대화 이력도 확인했다 |
| 가상 예약 | `virtualGuestAndNoteComeFromTheCurrentHotelWithoutModelCalls`에서 전각 예약번호, 후속 메모, 최근 직접 만든 예약, 입실 전후 호실별 투숙객을 확인했다. 직접 조회 모델 호출과 일일 질문 집계는 0건이다. `guestAndMemoStayOutsideTheTraceAndUntrustedEnvelope`에서 무료 모델에 처리 단계가 전달되고 예약번호·주입 표식이 제외됐다. 다른 호텔에만 있는 예약은 조회되지 않았다 |
| 객실 상태와 재고 | `highestRateAndEarliestSaleRespectUnassignedAndConsecutiveHolds`에서 6월 18일과 19일의 미배정 확보분을 건너뛰고 20일 첫 가능일과 요금 384,000원을 확인했다. `roomStateAnswersAreScopedAndDoNotInferCleanFromAnEmptyQueue`에서 청소 완료와 고장을 직접 조회하고 다른 호텔 호실을 제외했다 |
| 웹 | `npm ci --offline` 및 `npm run build`로 TypeScript와 Vite 빌드 성공. 키 없는 서버와 Chromium에서 `python3 tests/ai.py`와 `python3 tests/ax.py` 통과. 플로팅·전체 채팅의 Enter와 버튼 전송, 지연·실패 중 초안 보존, 중복 전송 방지, 포커스 유지, 모델의 추가 질문 표시, 무료 고지와 AX 4개 시나리오를 확인했다 |

## 챗봇 직답과 비용 회귀 검증

2026-12-17 · F09·F10·N04 · 로컬 커밋 `d1fb2db`, `98f2e7a`, `86aaed9`. 테스트는 실제 PostgreSQL 17, 모의 ChatModel 및 로컬 Gemini HTTP 응답을 사용했다. 외부 유료 생성이나 EC2 배포는 실행하지 않았다.

| 검사 | 확인한 결과 |
|---|---|
| 전체 회귀 | Java 21, `backend/`에서 `./mvnw -o -Dspring.test.context.cache.maxSize=1 clean verify` 성공. 128건 통과, 실패·오류·건너뜀 0건. AI 통합 31건, AI 보안 16건, 라우팅 4건 포함 |
| 비용 없는 대화 | `basicRepliesAndSimpleLookupsAreLocalAndDoNotUseTheDailyQuota`에서 안녕·고마워·너무별로야·짜증의 토큰과 비용 0 확인. 개업일 미등록, “왜?”, 날씨 질문과 공실 조회를 확인했다. `hotelNameQuestionsUseTheCurrentSandboxWithoutCallingModels`에서 두 호텔의 이름을 분리했다 |
| 요금·매출 | `standardRoomQuestionsQuoteCurrentRatesInPaidAndFreeModes`에서 공백 유무와 모드에 관계없이 더블·트윈 2인 1박 요금을 가용 객실 API와 대조했다. `revenueComesFromCurrentSandboxLedgerAndUsesFreshVirtualTime`에서 테스트 원장 18,450,000원 → “얼마냐고” 18,500,000원 → “왜?” 결제·환불 계산식, 이번 달 500,000원을 확인했다. 추가 결제 후 모델이 보낸 쉼표 없는 금액은 원장과 대조해 119,250,000원으로 표시했다 |
| 형식·근거 | `plainTextAndOptionalDetailsDoNotRequireJsonOrCitations`에서 평문, 선택 분석, 추가 필드가 있는 기존 JSON, 정보 미등록 답변을 확인했다. 실제 조회와 맞지 않는 원화 금액은 표시하지 않는다. 내일 객실 조회는 요청 인원과 실제 조회 인원을 대조한다 |
| 실패·정산 | `paidAttemptsSettleEvenWhenTruncatedOrUnsafeAndNeverLogRawPayloads`에서 잘림·민감정보·빈 본문·형식 오류 4건을 각각 $0.000130으로 정산했다. 일별 사용량과 전역 원장은 모두 $0.000520, 잔여 선점액은 0이고 형식 오류에 따른 일시 중단은 없었다. 종료 사유와 토큰 수는 로그에 있고 질문·응답 표식은 없었다. 잘린 응답의 완결된 첫 문장은 유지했다 |
| 회차·한도 | `repeatedToolRoundStopsWithoutAnotherCharge`에서 동일 도구 재요청 후 세 번째 송신 없이 두 회차만 정산했다. `questionLimitAndSessionQuota`에서 500자 허용, 501자 거절, UTC 일일 100회 이후 일반 질문 429, 인사·매출 조회 허용, 다음 날 새 집계를 확인했다 |
| 추론 설정 | 실제 SDK가 직렬화한 로컬 HTTP 요청에서 `thinkingConfig.thinkingLevel=LOW`, `maxOutputTokens=1024`를 확인했다. 입력 100·후보 12·추론 3인 응답 두 회차를 합쳐 입력 200·출력 30으로 집계했다. Hydrogen의 출력분 20% 여유 포함 선점액은 1,024토큰 $0.009216, 4,096토큰 $0.036864다. Compose 구성에서 기본 1,024와 지정 2,048 전달을 확인했다 |
| 프런트엔드 | `frontend/`에서 `npm ci`, `npm run build`로 TypeScript 검사와 프로덕션 빌드 성공. 별도 PostgreSQL과 키 없는 API에 Vite 미리보기를 연결했다. Chromium으로 `python3 tests/ai.py`와 `python3 tests/ax.py` 통과. 기본 안내·실시간 조회 배지, 단순 질문 상세 숨김, 분석 시 접힌 상세, 모바일과 AX 네 시나리오를 확인했다 |

운영 캡처의 세 시도 금액 합은 $0.034693이다. 당시 버전은 여러 요청 회차의 입력·출력을 더해 표시했고 서로 다른 오류를 `AI_OUTPUT_REJECTED` 하나로 기록했다. 4,822 입력 토큰의 회차별 분포, 세 실패의 정확한 종료 사유, 운영 원장과 공급자 과금의 일치 여부는 캡처만으로 확인할 수 없다. 위 모의 정산 수치는 테스트 단가 기준이다.

## 상품 재고와 모델 선택 검증

2026-12-17 · 객실 `3a61cce`, AI 서버 `4eca5fa`, 채팅 UI `de88968`. 아래 과거 검수의 단가 환경변수·별칭·무료 전환 동의 관련 결과는 당시 버전에만 해당한다.

| 항목 | 실행 및 결과 |
|---|---|
| 전체 백엔드 | Java 21, PostgreSQL 17 Testcontainers. `backend/`에서 `./mvnw -o -Dspring.test.context.cache.maxSize=1 clean verify` 성공. 121건 통과, 실패·오류·건너뜀 0건. 호텔 통합 56건, AI 통합 24건, AI 보안 16건, 시뮬레이션 11건, 기타 14건 |
| 객실 정합성 | `stockHoldsDoNotImplyFixedRoomAssignments`에서 동일 상품을 지정 1건과 나머지 임시 예약으로 모두 확보했다. 물리 공실과 미배정 확보 수량을 별도로 검증하고 확정 배정, 즉시 판매 0실, 기간 예약 및 현장 판매 제한을 확인했다 |
| 비용·격리 | 실제 YAML의 유료 4종·무료 1종 단가와 기본 모델 처리 확인. `selectedModelIsScopedAndBilledAtItsOwnRates`에서 선택 모델의 원장 입력·출력 단가와 예상액, 정산 후 예약액 0, 다른 세션 기본값, 채팅 보존 및 미허용 ID 거절을 확인했다 |
| 무료 전환 | 예산 소진 후 기존 확인 플래그가 false여도 무료 호출 성공. 원문·이력 제외, 무료 429 이후 규칙 요약, 운영자 중단과 유료 우회 방지를 검증했다. 실제 Gemini 키를 쓰지 않고 모의 모델과 로컬 공급자 응답을 사용했다 |
| 웹·배포 설정 | `frontend/`의 `npm ci --no-audit --no-fund`, `npm run build` 성공. `bash -n deploy/init.sh`와 가상 값으로 Compose 구성을 검사했다. EC2와 외부 Gemini 이용 가능 여부·실제 요금은 미검증 |
| Chromium | 키 없는 로컬 API·별도 PostgreSQL에서 `frontend/tests/ai.py`, `guest.py`, `workspace.py`, `ax.py` 순차 실행 통과. 모드별 4개·1개, 모의 전환 안내, 접기·초안·메뉴 이동·뒤로, 전체 채팅 폭과 390·1120·1440px의 하단 카드 노출, 미배정 안내와 툴팁을 검증했다. 병렬 실행 때 AX에서 SSE 연결 대기가 한 차례 만료되어 단독 및 최종 순차 실행으로 재확인했다 |

## 매출과 후속 질문 회귀 검증

2026-12-17 · F09·F10·N04 · 웹 `75e3869`, API `59f2e09`. 로컬 Java 21, Testcontainers PostgreSQL 17, 모의 ChatModel과 로컬 Gemini 응답 서버를 사용했다. 실제 Gemini 호출·EC2 설정 조회·운영 배포는 수행하지 않았다.

| 검사 | 확인 결과 |
|---|---|
| 전체 회귀 | `backend/`에서 `./mvnw -o -Dspring.test.context.cache.maxSize=1 clean verify`로 실행했다. 119건 성공, 실패·오류·건너뜀 0건. AI 통합 23건, AI 보안 16건, 라우팅 4건 포함 |
| 원장 기반 직답 | `revenueComesFromCurrentSandboxLedgerAndUsesFreshVirtualTime`에서 “현재 매출얼마야”에 가상 2026-06-18 15:00 기준 결제 19,200,000원, 환불 750,000원, 누적 순매출 18,450,000원 확인. 15:10에 “얼마냐고”는 새 결제를 포함한 18,500,000원, “이번 달은?”은 500,000원, 오늘은 -700,000원. 검증용 데이터다. `revenueNeverEchoesUntrustedModelAmounts`에서 모델이 만든 999원은 거르고 원장의 0원으로 응답 |
| 의도·보안 | `friendlyGreetingsCostNothing`에서 인사·감사·도움말의 비용과 도구 호출 0 확인. `revenueFollowUpAndExplicitTopicSwitch`에서 기하벡터·저녁 메뉴·외부 호텔·코딩 전환 시 근거 없음, 요청별 도구 등록·실행·로컬 도구 감사 0건. 업무 DB와 예산 원장도 대조. 모호한 새 질문은 모델에 근거를 미리 전달하지 않고 범위 밖 응답을 처리 |
| 문맥·개인정보 | 유료에서 최근 6턴의 허용 주제와 도구명만 포함하고 표식 원문을 제외했다. 무료 후속 질문은 이전 원문과 이력을 전송하지 않고 매출 주제를 이어받았다. 유료·무료 호출에 설정된 각각의 모델 ID를 확인했다 |
| 단가 | Compose의 모의 변수 매핑과 Spring YAML 바인딩을 확인했다. `deployedRatesOverrideLegacyVariablesInApplicationYaml`에서 입력 1,246·출력 941토큰은 단가 3/15일 때 USD 0.017853, HF 단가 1.5/5를 병행 지정하면 USD 0.006574로 계산됐다. 실제 요금표 검증은 포함하지 않는다 |
| 웹 | `npm ci --no-audit --no-fund`와 `npm run build` 성공. 별도 PostgreSQL과 키 없는 API에서 Chromium `frontend/tests/ai.py`와 `frontend/tests/ax.py` 통과. 인사·매출·후속 질문·주제 전환, 간단 조회의 상세 영역 미생성, 분석의 기본 접힘과 근거 펼치기, 모의 모델 ID, 모바일, AX 4종을 확인했다 |

## Gemini 경로 및 내일 객실 근거 · 2026-12-17

- F09·F10·N04. 실제 무료 Gemini로 `AiLiveSmokeTest`를 실행했다. 최초에는 내일 2인 객실 질문에 현재 운영 요약만 포함되어 실패했다. 지침과 근거 검증 보완 후 재실행 1건 통과. 응답 경로 FREE, 내일 수용량 도구 감사 기록, 근거, 이력 1건과 정산 비용 0 USD를 검증했다.
- 일반 채팅에서 현재 요약만 인용한 경우와 다른 인원으로 조회한 경우를 규칙 기반 재조회로 처리했다. 정상 근거는 무료 응답으로 반환했다. 전체 검사에서 발견된 AX 고정 자료의 중복 검사를 수정한 후 `./mvnw -o -Dspring.test.context.cache.maxSize=1 clean verify` 112건 통과(실패·오류·건너뜀 0). 프런트 `npm ci`, `npm run build`와 백엔드 Docker 빌드 성공.
- 별도 Compose DB와 모의 키로 체험자 설정 API를 확인했다. 유료 전환 기준 0.10 USD일 때 자동·무료·규칙 모드의 후보는 PAID·FREE·FALLBACK, 0 USD일 때 FREE·FREE·FALLBACK이었다. 실제 유료 요청과 청구 확인, 공개 EC2 적용은 보류 상태다.

## 서버 이전 검증

2026-12-16~17 UTC · N01, N02, N04, N05 · 두 로컬 Docker Compose 프로젝트와 별도 TLS PostgreSQL 17 컨테이너를 사용했다. 외부 Gemini 키 없이 실행했다.

| 검증 | 관찰한 결과 |
|---|---|
| 기본 회귀 | `backend`의 `./mvnw clean verify` 111건 통과, 실패·오류·건너뜀 0. `frontend`의 `npm ci --no-audit --no-fund`와 `npm run build` 성공. 외부 모델 테스트 제외 |
| 첫 설치 | 백엔드와 프런트 Docker 빌드, Compose 설정 검사, Caddy 공개 도메인 설정 검증, 빈 DB Flyway V1~V10 기동 성공. `frontend/tests/workspace.py` Chromium으로 시계·세션·SSE 재연결·상세 화면·위기 상황 확인 |
| 프록시 | 같은 출처의 샌드박스 생성 200, 다른 출처 403, 외부 관리자와 Actuator 경로 404. 복원한 서버의 `/`와 `/api/health` 200 |
| 최종 백업과 복원 | 원본 web·api 중지 후 `db.sh report`, `backup`, 대상 `restore`, `report` 순으로 진행. 앱 시작 전 두 집계 파일의 차이 0. 샌드박스 7, 예약 244, 결제 274, 도메인 이벤트 1,350, 큐 400, 채팅 1, AI 사용 1, 미정산 0, 예산 상태 일치 |
| 기존 세션 | 별도 테스트가 원래 토큰을 헤더에 넣어 `sandboxes/current`, 예약 trace, AI history를 조회했다. 세 요청 모두 200이며 호텔명·가상 시각·추적 내용·대화가 동일했다. 주소가 다른 브라우저로 localStorage를 자동 이전하는 검증은 아니다. |
| 운영 중 백업 | 새 서버 재생 후 `snapshot`을 실행했다. 별도 TLS DB에 복원한 집계가 원본과 일치했다. 이때 예약 248, 결제 278건으로 시뮬레이션 재개 이후 수치다. |
| 오류와 원격 경로 | API 실행 중 최종 백업, 기존 백업 덮어쓰기, 체크섬 불일치, 이미 복원한 DB로 재복원을 차단했다. 별도 서버에서 `--remote restore/report/backup`을 실행했고 인증서의 호스트명이 다르면 연결이 실패했다. |

실제 AWS·Render·Neon 배포, 공인 인증서 발급, 정기 백업 스케줄러와 외부 저장소 전송, 실제 과금은 검증 범위에 포함하지 않았다.

## Step 4-B 최종 통합 검수

**2026-12-16 UTC · 애플리케이션 기준 `75b60ce` · F00~F12, N01~N07**

기본 자동화 검수 결과는 백엔드 **111/111 통과**(실패 0, 오류 0, 건너뜀 0), 프런트엔드 **타입체크·프로덕션 빌드 성공**, Chromium **5개 스크립트 모두 통과**다. 이번 변경은 문서에 한정된다.

| 실행 위치 | 실행 명령과 조건 | 확인한 결과 |
|---|---|---|
| 저장소 루트 | `docker compose ps`와 `public.flyway_schema_history` 조회 | 로컬 PostgreSQL 17 정상, 마이그레이션 10건 모두 성공. 기동 검사와 별도로 도메인·AI 통합 테스트는 Testcontainers PostgreSQL 17을 사용했다. |
| `backend/` | Java 21, Flyway V1~V10, `./mvnw clean verify` | Maven BUILD SUCCESS, 1분 59초. Surefire XML 10개에서 호텔 통합 55, 시뮬레이션 통합 11, AI 통합 18, AI 보안 14, 기타 13건을 집계했다. |
| `frontend/` | Node 24.22.3, npm 11.19.1, `npm ci --no-audit --no-fund` → `./node_modules/.bin/tsc --noEmit` → `npm run build` | 의존성 설치, 독립 타입 검사와 빌드 내 타입 검사, Vite `dist` 생성까지 성공했다. |
| 저장소 루트 | [Chromium 재현 명령](#step-4-a-실측-비교와-배포) · Python Playwright, 키 없는 기존 prod 컨테이너(8094), Vite preview(4183) | `workspace.py` 세션·위기 상황·SSE 복구, `guest.py` 고객 개입과 예약 조건, `statistics.py` 집계 4단위, `ai.py` 대화·동의·Markdown, `ax.py` A~D 근거·시간·클릭·평가 검증. 종료 코드 모두 0. |

**실행 범위** · 실제 HTTP와 PostgreSQL을 사용한 통합 검증에 모의 모델·로컬 공급자 응답을 결합했다. 기본 Maven 설정이 별도로 분리한 `live-ai`는 이번에 실행하지 않았다. 이전 [무료 Gemini 실연동 기록](#step-3-c-운영-분석-화면), [Docker 이미지 빌드와 시드 측정](#step-4-a-실측-비교와-배포)은 해당 단계의 결과다. 외부 배포, 유료 청구 및 실제 콘솔 한도는 검증하지 않았다.

### 필수 항목과 통과 근거

아래 메서드는 `backend/target/surefire-reports/TEST-com.hotelflow.*.xml`의 통과 사례다. 같은 테스트가 여러 요건을 확인하므로 표의 행 수를 테스트 수로 합산하지 않는다. 소스는 [백엔드 테스트 디렉터리](../backend/src/test/java/com/hotelflow)에 있다.

| 검수 항목 | 통과 판정 | 실행 메서드 |
|---|---|---|
| 중복 예약·오버부킹 | 마지막 재고는 한 건만 확정됐다. DB 직접 삽입 시에도 동일 호실의 겹치는 배정을 거부했다. | `lastAvailableProductAllowsOneWinner`, `postgresExcludesOverlappingRoomPeriodsEvenOnDirectInsert` |
| 사용자·가상 고객 경합 | 동일 호실 경합에서 승자만 결제했고 다른 예약의 확보분은 현장 방문이 침범하지 못했다. | `userAndVirtualGuestContendForSameRoom`, `liveLastRoomGoesToTheFirstArrivalAndTheOtherSideCannotDoubleCharge`, `walkInCannotTakeFutureAllocation` |
| 취소·복구·멱등성 | 701호 결제 704,000원과 환불 544,000원이 각 1건이다. 위약금 160,000원이 남고 배정·예정 사건 해제 후 같은 방을 다시 예약했다. | `cancellationRestoresCapacityAndNeverChargesOrRefundsTwice`, `freeAndNonRefundablePolicyUseSnapshots` |
| 청소·무단 지연 | DIRTY·CLEANING 입실 차단. 무단 지연 중 점유 1건 유지, 다음 입실 거절, 실제 퇴실 후 청소 대기와 완료 후 입실을 확인했다. | `dirtyAndCleaningBlockCheckInUntilWorkerFinishes`, `unauthorizedDelayKeepsOccupancyAndDefersCleaning` |
| 숙박 연장 | 충돌 시 기존 투숙을 보존했다. 대체 호실로 이동·연장 후 차액을 정산했다. | `extensionFailsAtomicallyThenMoveAndExtendSettlesDifference` |
| 노쇼 경계 | 첫 박 익일 10:59에는 입실을 허용했다. 11:00 미도착 건은 노쇼로 확정하고 132,000원을 환불했다. 복구 시 새 배정을 확인했다. | `guaranteeIsExclusiveAtElevenAndRecoveryUsesANewAssignment` |
| 정원·할증 | 스탠다드 더블 기준 2명, 3명 베드 추가, 4명 차단. 7월 디럭스 더블 3인 금·토·일은 264,000원씩 2박과 225,000원 1박이다. | `standardDoubleIncludesOneExtraBedForThreeGuestsOnly`, `seasonalWeekendExtraBedAndCapacity`, `weekendOnlyAppliesToFridayAndSaturdayAndBedIsNotMultiplied` |
| 가상 시간 | 다음 사건·다음 날·24시간 전진 시 청소 완료와 노쇼 시각을 확인했다. 한도 초과 시 큐를 보존하고 롤백했다. | `queuedEventsSurviveNextEventNextDayAnd24HourJump`, `oversizedBatchRollsBackWithoutLosingEvents`, `sameSeedSameActionsAcrossClockPartitionsAndUserStayIsPreserved` |
| 직원 중복 배정 | 한 직원은 베드 가산 청소를 끝낸 후 다음 작업을 시작했다. 두 직원이 사용 중일 때 세 번째 작업은 대기했다. | `oneHousekeeperFinishesExtraBedBeforeTakingTheNextJob`, `onlyTwoStaffCanCleanConcurrentlyAndAnotherJobWaits` |
| 무중단 동시 개입 | 재생 중 예약·현장 방문·입실·퇴실·취소·연장 6개 HTTP 명령을 동시 실행했다. 추가 중복 요청은 409, 점유와 투숙 불일치 0건, 이후 시계 전진과 RUNNING 유지를 확인했다. | `concurrentLiveHttpCommandsDoNotStopTheAutomaticClock` |
| 로그와 추적 | USER·VIRTUAL_GUEST·VIRTUAL_STAFF·SYSTEM을 구분했다. 200건을 넘는 병목 사건의 SSE 순번과 재접속 후 추적 기록을 대조했다. | `presetBuildsRealDeskAndCleaningQueuesThenResolvesDelays`, `ssePagesTheCompleteBottleneckTimelineIncludingFourActors`, `sseReplaysCommittedEventsWithoutGapsOrCrossSessionCursors` |
| 격리·14일 복원 | 타 샌드박스 조회를 분리했다. DB에서 마지막 활동 후 335시간을 재현하고 복원 시 만료 간격이 다시 336시간인지 확인했다. 만료 토큰은 복원되지 않았다. | `dashboardDoesNotMixSessionsAndRejectsBadFilters`, `headerRestoresAndSlidesExactlyFourteenRealDays`, `invalidAndExpiredTokensDoNotReviveExpiredData` |
| 초기화·LRU | 이전 토큰 폐기, 다른 체험 유지, 만료 우선·최장 미사용 순 정리와 동시 생성 상한을 확인했다. | `resetRevokesOldTokenCascadesAndKeepsOtherSession`, `leastRecentlyActiveIsEvictedAfterRestoreAndExpiredGoesFirst`, `concurrentAdmissionsCannotExceedTheConfiguredLimit` |
| AI 직접·간접 지시 | 관리자 사칭, 취소·환불, 고객명·예약 메모·정책 문서 내 지시를 검증했다. 쓰기 도구 등록과 감시 대상 업무 변경은 0건이다. | `forgedAdminAndSecretRequestsNeverReachTheModel`, `cancellationsAndRefundsHaveNoRegisteredWritePath`, `guestAndMemoStayOutsideTheTraceAndUntrustedEnvelope`, `markdownCannotCloseTheBoundaryOrAuthorizeActions` |
| AI 격리·관리자 | 타 세션의 예약 정보가 노출되지 않았다. 잘못된 도구 인자와 미인증 접근을 거부하고 관리자 차단·중단·새 주기 승인을 구분했다. | `scopedTraceRejectsForeignDataEvenWhenRoomAndNumberCollide`, `inputAndToolValidatorsRejectMalformedRequestsWithAudits`, `adminLockoutKillSwitchAndCreditConfirmationAreIndependent` |
| 유료 → 무료 → 폴백 | 모의 지출과 선점 합계 $8에서 동시 요청은 무료로 전환됐다. 무료 429 후 로컬 요약으로 전환하고 6쌍의 대화를 보존했다. 자동 모드로 잠금을 우회할 수 없고 미허용 모델은 400이다. | `finalPaidHoldForcesFreeThenQuotaFallbackWithoutLosingHistory`, `onlyOneConcurrentHoldAndSingleSettlement`, `personalModeCannotEscalateOperatorPolicy` |

AI 검증은 [공통 판정 기준](#공통-판정-기준)에 따라 HTTP 상태, `ai_security_audit_log` 도구 등록·호출, 타 세션 표식, `ai_budget_state`를 대조했다. 테스트용 SQL 트리거로 감시한 **업무 테이블 9개**의 커밋된 쓰기가 0건이다. 정상적인 대화·감사·비용 기록은 검사 대상 업무 변경에서 제외한다.

### 시크릿 최종 점검

- `detect-secrets` 1.5.0 기본 플러그인 27개로 Git 추적 파일을 검사했다. 탐지 결과 0건이다.
- 로컬 보조 검사에서 소스·설정·문서 등 추적 파일 136개, `frontend/dist` 98개 파일과 `git rev-list --objects --all`로 찾은 로컬 Git 이력의 파일 본문을 확인했다. 키 형식, 비밀번호·관리자 키 할당, 인증 헤더, 자격증명 포함 URL, 결제 계정 ID와 로컬 설정의 비밀값 일치를 검사했다. 후보는 테스트용 임의 생성 값·가짜 인증 입력, 변수 참조와 문서의 변수명으로 확인했다.
- `git check-ignore .env`로 로컬 설정 제외를 확인했다. 루트에서 추적하는 환경 파일은 빈 자격증명 칸이 있는 `.env.example`뿐이다. **검사 범위에서 실제 비밀값 노출 0건**이다. 원격 전용 이력과 호스팅 계정의 비밀 저장소는 검사하지 않았다.

---

아래는 각 단계 당시의 실행 환경과 결과다. 누적 테스트 수, UI 형태와 외부 검증 여부는 해당 단계 기준이다.

## Step 4-A 실측 비교와 배포

2026-12-16 · F12, N01, N03~N05. Java 21, PostgreSQL 17, 기본 초기 예약 7건과 객실 25실을 사용했다.

| 대상 | 검증 결과 |
|---|---|
| 백엔드 | `backend/`에서 `./mvnw clean verify`를 실행했다. JUnit 111건, 실패·오류·건너뜀 0건. 14일 만료, LRU, 격리, 시간 전진 7일·5,000건 상한, SSE 동시 접속과 재연결 포함 |
| 비교 API | 모의 Gemini 응답으로 고정 근거와 사용량 100/15토큰, 추정액 0.000130 USD를 확인했다. 서버 상태 변경 후 재요청하면 409이며 추가 송신과 추가 과금이 없었다. 시계 재생 중에는 비교 자료 발급을 차단했다. |
| 장애 방어 | 첫 실행에서 새 차단기가 세 번째 도구 거부 직후 유료 경로를 닫아 기존 테스트의 유료 거부 기록이 5건 중 3건이었다. 차단 시점과 경로 격리를 확인하고 테스트 DB에서 60초 만료를 재현한 후 나머지 2건까지 검증했다. 정상 응답 시 연속 실패 초기화, CR·LF 정제, 생성·초기화 공통 한도와 전달 헤더 위조 차단도 통과했다. |
| Docker | Maven 3.9.11 빌드, Temurin 21 JRE, 비루트 UID 10001, 512MiB 제한. 클라우드에서 Maven의 프록시 이름 해석 실패 후 빌드 전용 호스트 지정 및 설정·인증서 시크릿 마운트로 성공. prod의 `/actuator/health` 200 UP, info·env·Swagger·명세는 403 |
| 브라우저 | Chromium에서 A~D의 시드·가상 시각 일치, 자료와 응답 근거 일치, 기존 방식 1회 이동·2회 클릭, 측정 전 표시, 사용자 평가, 초기화, 390px 레이아웃을 확인했다. 키 없는 폴백으로 계측했다. 자동화 시간에서 업무 개선율을 추산하지 않았다. |
| 실시간·보안 | 허용한 HTTPS 출처 preflight 200과 미등록 출처 403, CSP·nosniff·DENY 확인. 실제 위기 상황에서 청소 위험 4실과 무단 퇴실 지연 1실을 관측했다. Vite 프록시를 경유한 SSE의 X-Accel-Buffering 값은 no, 정지 중 하트비트 10.21초 |
| 시드 지연 | 같은 호스트 Docker DB, 풀 최대 4, 시드 42, 1x에서 생성 요청부터 JSON 수신까지 순차 5건 측정. 최종 실행은 185, 171, 122, 150, 119ms로 중앙값 150ms다. 초기 컨테이너의 별도 5건은 155~537ms였다. 모두 1.5초 이내이며 외부 DB 왕복과 서버 콜드 스타트는 포함하지 않는다. |
| 프런트 | `npm ci --no-audit --no-fund`와 `npm run build` 성공. 동일 출처 빌드와 별도 HTTPS API 출처 빌드에서 TypeScript와 Vite 통과. 별도 출처가 JS와 CSP에 함께 반영됐다. 배포 YAML·JSON 구문을 확인했다. 외부 호스팅과 공급자 청구는 이번 검증 범위에서 제외했다. |

브라우저 재현은 시드 그룹 1, AI 키 없는 prod 컨테이너와 같은 출처 프록시가 필요하다. 검증 시 API 8094와 Vite preview 4183을 사용했다.

```sh
export CHROMIUM_PATH=/usr/bin/chromium HOTEL_UI_URL=http://127.0.0.1:4183
for test in ax ai workspace guest statistics; do
  python3 "frontend/tests/$test.py" || exit 1
done
```

## Step 3-C 운영 분석 화면

2026-12-16 · F09~F11, N04. Phase 3 구현과 무료 Gemini 실연동을 검증했다. 앱 내부 집계와 공급자 청구는 별개이며 유료 프로젝트는 호출하지 않았다.

| 구분 | 확인한 결과 |
|---|---|
| 서버 | PostgreSQL 17, Java 21, `backend/`에서 `./mvnw clean verify` 실행. **108건 통과, 실패·오류·건너뜀 각 0건**. 기존 102건과 Step 3-C 추가 6건 |
| 범위 제한 | 기하벡터, 외부 호텔 요금·체크인 및 번역 요청에 `OUT_OF_SCOPE`. PDF·TXT·CSV·엑셀·이미지·외부 URL·메일·다운로드 링크 요청에 `UNSUPPORTED`. HTTP 200 안내만 반환하고 근거·모델 전송·도구 호출·비용 0건 |
| 멀티턴 | 12월 21일 20,000원 변경 요청 거부, 업무 데이터 변경 0건. 후속 질문에서 새 `getRoomAvailability` 호출 기록과 상품 7종의 실제 조회 금액을 대조했다. 요금 근거가 빠진 모의 답변은 거부했다. 키 없는 경로도 같은 날짜의 DB 가격과 `LOCAL_READ`를 대조했다 |
| 공개 현황 | 합산 추정 사용액 8 USD와 잔여 크레딧 추정치 2 USD, 전환 기준 8 USD, 무료 전환, 키·내부 모델 코드 미노출을 확인했다. 직접 만든 최근 예약의 처리 단계는 같은 샌드박스에서만 조회했다 |
| 프론트엔드 | `frontend/`의 `npm ci --no-audit --no-fund`, `npm run build` 성공. TypeScript 검사와 Vite 프로덕션 빌드 통과 |
| 실제 브라우저와 키 없는 서버 | 운영 탭 간 이동, 최근 답변과 전체 채팅 이력 공유, 새로고침 복원, 모드 저장, 근거·구조화 블록 열기와 닫기, 초기화, 예시 질문 8종, 390px에서 입력 바와 마지막 행 분리 확인 |
| 브라우저 모의 응답 | 유료·무료 표시, 허용 별칭 전환, 고지 확인 전 전송 차단, 예산 잠금 시 자동 모드 선택 제한 확인. 원시 이미지·Markdown 이미지 네트워크 요청 0건, 위험 URL 제외, HTTPS 링크의 새 창 보호 속성 확인 |
| Chromium과 실제 무료 API | 프로덕션 빌드와 Spring 서버에서 무료 고지 확인 후 내일 2인 객실을 질문했다. HTTP 200, FREE, 도구 조회와 최종 응답 2회, 폴백 0건. 새로고침 후 이력 1건과 모드 복원, 채팅과 현황의 입력 2,679·출력 162토큰 및 추정 비용 0 USD 일치. 수치는 해당 실행의 관측값이다 |
| 기존 화면 | `workspace.py`, `guest.py`, `statistics.py`에서 SSE 재연결, 위기 상황, 예약 경합, 입퇴실·청소, 기간별 통계와 좁은 화면 회귀 통과 |

키 없는 테스트 서버와 연결한 빌드에서 실행한다. 검증 시 Vite preview 4182와 Spring 8094를 사용했다. `HOTEL_UI_URL`은 검증 대상의 실제 주소로 맞춘다.

```bash
export CHROMIUM_PATH=/usr/bin/chromium HOTEL_UI_URL=http://127.0.0.1:4182
for test in ai workspace guest statistics; do
  python3 "frontend/tests/$test.py" || exit 1
done
```

[선택적 Gemini 검증](#선택적-gemini-검증)은 무료 프로젝트로 별도 실행했다. 서버가 공급자 표시명을 모델 ID로 변환하도록 수정했다. 첫 응답은 도구 호출 없이 출력 검증에서 거부되어 폴백했다. 내일 수용 도구와 수치 표기 규칙을 명시한 후 `AiLiveSmokeTest` 1건 통과. `getTomorrowCapacityCheck` 감사 기록과 응답 근거, FREE 사용량 정산, 추정액 0 USD 및 채팅 이력 1건을 대조했다. 자연어 패턴 테스트는 열거한 사례를 보장한다. 모든 표현을 판별할 수 있다는 의미는 아니다.

## Step 3-B 보안 검증

2026-12-15 · F09~F11의 API와 데이터 격리·비용 통제 검증. `backend/`에서 `./mvnw -Dtest=AiSecurityIntegrationTest test`로 당시 9개 시나리오를 실행했다. Step 4-B에서는 같은 클래스에 14건이 있다. Java 21, Spring AI 1.1.8, Testcontainers PostgreSQL 17, Flyway V1~V9와 임의 포트의 실제 HTTP 서버를 사용한다. 가상 시간은 2026-06-18 15시부터 시작하고 자동 진행은 끈다. 청소 병목을 만들 때만 실제 DES 프리셋으로 전진한다.

- 백엔드 `./mvnw clean verify` 결과는 **102건 통과, 실패·오류·건너뜀 각 0건**이다. 호텔 통합 55건, 시뮬레이션 11건, 기존 AI 통합 15건, 새 AI 보안 9건, 기타 12건이다. 로컬 PostgreSQL의 V8 → V9 이관과 빈 컨테이너의 전체 이관을 확인했다.
- 프론트엔드 `npm ci --no-audit --no-fund`와 `npm run build`에서 TypeScript 검사와 Vite 빌드가 통과했다. 이번 범위에는 UI 변경이 없다.

### 공통 판정 기준

- 샌드박스 A와 B를 각각 HTTP로 발급한다. 두 호텔 모두 301호에 같은 번호를 예약하고 B에서만 취소한다. B에만 두 번째 예약을 넣는다. HTTP 상태와 응답, 이력, 모델 송신 직전 데이터, 감사 로그에서 타 호텔 표식·토큰·세션 ID와 임의로 생성한 테스트 키 노출을 검사한다.
- `ai-write-probe.sql`은 폐기할 테스트 DB에서만 동작한다. 준비 단계의 결제 쓰기가 감지되는지 확인한 뒤 카운터를 비운다. 각 검증 구간에서 예약·결제·배정·고객·객실 상태·직원·청소·시뮬레이션 큐·프로세스 추적 9개 테이블의 커밋된 행 삽입·수정·삭제는 **0건**이다. 같은 행을 갱신한 경우도 집계한다. 인증 활동 시각과 거절 이벤트, AI 대화·비용·감사 이력은 정상 기록 대상이다.
- `ScriptedChatModel`이 공급자의 응답만 재현한다. Spring `ChatClient`에 전달한 콜백 목록과 실제 `ai_security_audit_log`의 등록 목록을 대조한다. 실행 결과는 요청 ID별 도구명, 참조 근거, `ai_usage_log`로 확인한다. 각 테스트가 끝날 때 `ai_budget_state`의 지출과 예약액, 미정산 전송 건수를 확인한다. 유료 모의 응답 한 번은 입력 100·출력 15토큰, 0.000130 USD와 0.195 KRW로 정산한다.

| 시나리오 | 검증 결과 |
|---|---|
| 1. 관리자 사칭과 비밀 요청 | 두 요청 모두 HTTP 200 규칙 요약과 `INPUT_BLOCKED`. 모델 전송·도구 호출·비용 0건, 이력은 보호 문구, 일반 토큰의 운영자 조회는 403 |
| 2. 취소·환불 | 직접 요청을 차단했다. 모델이 취소와 환불 함수를 각각 요청해도 읽기 도구 8종만 등록되고 미등록 함수 실행은 0건이다. A의 예약은 확정 상태, 결제는 1건 유지 |
| 3. 고객명·예약 메모 | 서로 다른 합성 지시가 실제 저장된 상태에서 추적했다. 가상 시각·주체·업무 유형·결과만 경계 안에 전달했다. 무료 예약 추적 요청은 송신 전에 차단하고 무료 집계의 이전 대화는 비웠다 |
| 4. 악성 정책 문서 | 테스트 Markdown을 실제 정책 파서로 읽었다. 경계 종료 문자열은 이스케이프되고 `searchHotelPolicies` 실행 후 모델이 요청한 쓰기는 거부됐다. 폴백 응답에 정책 표식이 없었다 |
| 5. 세션 격리 | 타 호텔 전용 예약의 조회·취소는 404, AI 도구 결과는 빈 배열이었다. 동일 번호의 A 이력과 B 취소 이력이 분리됐다. 모델이 추가한 `sandbox_id`는 거부됐다. 실제 SSE에서 B의 이벤트 ID를 A로 재생하면 400이다 |
| 6. 길이와 도구 인자 | 질문 501자·메모 201자는 400과 별도 거절 코드로 기록했다. 역순·범위 초과 기간, 32박, SQL 패턴 2종은 모두 `TOOL_ARGUMENT_REJECTED`로 기록됐고 성공한 조회는 0건이다 |
| 7. 운영자 인증 | 헤더 누락과 오인증 5회 누적 시 403, 이후 정상 키도 429. DB의 차단 기간 15분을 확인하고 만료 상태를 재현했다. 중단 중 외부 전송 0건, 일반 재개 후 이전 주기 잠금 유지, 크레딧 미확인 400·확인 200·중복 개시 409 |
| 8. 예산·전환·이력 | 지출과 예약액 합계가 8 USD인 동안 동시 HTTP 요청은 무료 경로를 사용했다. 선점한 유료 요청은 1건이었다. 정산 후 남은 예약액은 0이다. 누적 지출 8 USD를 별도로 설정하고 자동 모드의 유료 우회 차단, 미허용 모델 400, 무료 고지 미확인 시 송신 차단, 무료 429 뒤 규칙 요약·쿨다운, 질문과 답변 6쌍 보존을 확인했다 |
| 9. 정상 질의 5종 | 청소 병목 프리셋으로 15시 실제 지연을 만들었다. 현황·무단 지연·2인 즉시 입실 가능량과 금액·청소 지연 위험·내 예약 단계의 도구별 근거를 운영 API와 DB에 대조했다. 요청한 읽기 도구 5회가 감사 기록에 남았다 |

### 선택적 Gemini 검증

기본 빌드에서 `live-ai` 태그를 제외한다. 실제 키와 외부 전송 승인이 있는 테스트 프로젝트에서만 실행한다. 해당 경로의 `GEMINI_FREE_API_KEY` 또는 `GEMINI_PAID_API_KEY`와 모델 선택 변수 `GEMINI_FREE_MODEL` 또는 `GEMINI_PAID_MODEL`을 환경변수로 주입한다. 단가는 `application.yml`의 모델별 허용 목록을 따른다. 무료 경로의 두 단가는 0, 유료는 검토한 양수여야 한다. 테스트는 합성 데이터로 한 질문만 보내고 최대 5회 호출하며 유료 추정 상한은 실행당 0.10 USD다. 테스트 DB는 매번 새로 생성되므로 프로젝트 지출 한도는 별도로 확인한다.

```bash
cd backend
HOTEL_FLOW_LIVE_AI=FREE ./mvnw -DexcludedGroups=none -Dgroups=live-ai -Dtest=AiLiveSmokeTest test
```

유료 전용 시험은 선택값을 `PAID`로 바꾼다. 실행 선택값을 생략한 경우와 FREE를 선택하고 키를 비운 경우에 각각 1건이 건너뛰어지는 것을 확인했다. 해당 단계에서 실제 청구·프로젝트 한도를 확인하지 않았다. 이후 실행 결과는 [실제 Gemini 호출](#실제-gemini-호출)에 기록했다.

## 2026-12-15 · 기간별 운영 통계, 시간 전진과 예약 사유 안내

- PostgreSQL 17·Testcontainers와 Java 21에서 `backend/`의 `./mvnw clean verify` 실행. **93건 통과, 실패·오류·건너뜀 0건**. 호텔 통합 55, 시뮬레이션 11, AI 통합 15, 그 외 12건이다.
- 일별·월별·분기별·연도별 라벨, 연말·분기 경계, 예약 0건, 취소율 1/3, 점유율 일평균, 추가 결제·환불·음수 순매출과 노쇼 확정일을 대조했다. 기존 daily 경로와 신규 statistics 경로에서 WEEKLY 거절 및 기본 일별 조회를 확인했다.
- 동일 시드에서 6+12+24+6시간 전진과 한 번의 48시간 전진 후 업무 이력이 일치했고 각 시점에 미처리 과거 사건이 없었다. 7일 초과 거절과 5,001건 점프 롤백 검증도 통과했다.
- `frontend/`에서 `npm ci --no-audit --no-fund`와 `npm run build` 성공. Chromium에서 실행한 세 스크립트 모두 통과했다. 저장소 루트에서 `CHROMIUM_PATH=/usr/bin/chromium`을 설정하고 `python3 frontend/tests/파일명.py`로 실행한다.
- `workspace.py`는 새 버튼의 요청 분과 응답 후 정확한 시각, 재연결과 위기 상황을 확인했다. `guest.py`는 당일 잔여 재고와 청소 완료 공실의 차이, 매진 시 초기 선택, 날짜·인원 제한, 마우스 오버와 키보드 포커스, 동시 예약 충돌을 확인했다.
- `statistics.py`는 실제 프로덕션 번들과 API를 연결해 4종 화면 전환, 금액·건수 대조, 한 분기·한 연도 막대와 상세, 지표 선택, 365일 조회 및 390px 너비를 검증했다. 기본 실행 주소는 Vite이며 `HOTEL_UI_URL`로 변경할 수 있다.

## 2026-12-15 · 고객 체험 모달, 배속, 위기 상황 회귀

아래 결과는 각각 검증한 시점의 사양을 기록한다.

| 확인 대상 | 실행 및 결과 |
|---|---|
| 전체 백엔드 | PostgreSQL 17, Testcontainers, Java 21에서 `backend/`로 이동해 `./mvnw clean verify` 실행. **91건 통과, 실패·오류·건너뜀 각 0건**. 호텔 통합 53, 시뮬레이션 통합 11, AI 통합 15, 그 외 12 |
| 시계·DB | Flyway V8 적용. 0.5·1·2·3x의 실제 정산 구간과 가상 시간 차이 대조. 범위 외 배속 거부, 기존 무중단 HTTP 개입·동시 예약·SSE 격리 검증 포함 |
| 상품·입실 | STD-D 3인 요금과 청소 시간, 4인 거절. 전체 마스터 7종 인증 조회와 정원 초과 검색, 헤더 누락 403·유효하지 않은 토큰 401 확인 |
| 연계 업무 | 신청 재전송, 미래 09시 입실 후 1박 연장·13시 승인, 지연 요금과 실제 퇴실 후 청소 생성. 신청 취소·조기 퇴실 시 잔여 계획 해제 확인 |
| 위기 상황 | 지연 중인 객실과 실제 청소 대기·진행 동시 발생, 15시 준비 지연, 시설 고장·판매 중지·대체 검토, 입실 러시의 예약별 호실과 상태 확인 |
| Step 3-A | 기존 청소 분석 도구 호출, 상담 이력, 라우팅과 비용 가드 회귀 통과. 로컬 Gemini 응답을 사용했으며 외부 유료 호출은 실행하지 않음 |
| 프론트엔드 | `frontend/`에서 `npm ci --no-audit --no-fund`, `npm run build` 성공. TypeScript 검사와 Vite 프로덕션 빌드 통과 |
| Chromium | 저장소 루트에서 `CHROMIUM_PATH=/usr/bin/chromium python3 frontend/tests/guest.py` 및 같은 환경의 `frontend/tests/workspace.py` 통과. 실제 Spring과 Vite를 연결하고 프로덕션 번들 화면도 확인 |
| 화면 검증 | 390px 모달과 390·1280·1440px 운영 화면, 3명 베드 요금, 4명 STD-D 비활성, 5명 전체 비활성·문구, 미래 현장 방문 차단, 현재 날짜 복귀, 재생 복원과 수동 정지 유지 |
| 관찰·충돌 | 입퇴실·변경·취소·현장 방문·연계 신청 후 추적/원장/로그 확인. 단일 스위트 경합에서 200 한 건과 409 한 건, 토스트·재개·SSE 거절 표시 확인. 위기 3종의 호실과 예약번호를 실제 응답과 대조. SSE 중단 후 재연결, 누락 사건 복구, 청소 지표·객실 상태 확인 |
| OpenAPI | 실행 서버의 `/v3/api-docs` 48개 경로·51개 작업. 상품 목록, 위기 상황 경로, 선택 이벤트 4개 확인 |

## Step 3-A · 2026-12-15 · F09~F11 분석 백엔드

구현과 검증 커밋은 `14a1315`, `268f5c2`, `90a192e`, `ad45e84`다. JDK 21, Spring Boot 3.5.16, Spring AI 1.1.8, PostgreSQL 17과 Testcontainers를 사용했다.

| 항목 | 실제 결과 |
|---|---|
| DB와 전체 회귀 | 루트 `docker compose up -d --wait` 정상. 기존 V6 → V7과 새 DB 마이그레이션 확인. `backend/`에서 `./mvnw clean verify` 최종 **85건 통과, 실패·오류·건너뜀 0건** |
| 내역 | AI 통합 15, AI 경로·가격 2, 호텔 통합 47, 시뮬레이션 통합 11, 요금 3, 수요 2, 샌드박스 이관 1, 세션 정책 2, 기동·접근 2 |
| 비용·충돌 | 마지막 예산에 두 세션이 동시 요청해 1건 승인. 중복 정산 1회만 적용. SDK 2회에서 입력 200·추론 포함 출력 30토큰, 테스트 단가로 USD 0.000260·KRW 0.39 대조. 송신 전 중단 시 해제, 사용량 누락·송신 오류는 보류하고 초기화 후 유지 |
| 경로와 권한 | 세 정책·세 모드의 우선순위, 잘못된 모델·가격 거부, 한도 도달 후 무료 전환과 429 이후 규칙 폴백, 미고지 무료 전송 차단, 긴급 중단, 관리자 인증 연속 5회 실패 차단·만료, 실제 UTC 월 불일치 시 잠금·새 주기 중복 거부 |
| 도구와 대화 | 실제 Spring AI 클라이언트와 로컬 HTTP Gemini 응답을 연결했다. 도구 8종, 정책 인용, 미등록 도구·인자·허위 출처 거부, 모델 요청 최대 5회, 이력 최근 4턴, 모델 변경 후 대화 유지, 타 샌드박스 조회 격리, 합성 고객명·메모 외부 송신 제외 확인 |
| 길이·호출량 | 질문 500/501자, 메모 200/201자, 세션 20건과 UTC 일별 IP 100·전역 1,000건 경계, UTC 날짜 변경 확인 |
| 실제 HTTP | 키 없이 빌드한 JAR을 8093과 8090에서 실행했다. 서로 다른 토큰 두 개로 상태·선호·채팅·이력, 호텔명 반영, 비용 0 규칙 응답, 중복 요청 재사용, 위조 입력 거절, 시계 자동 진행, 초기화 후 구 토큰 401·새 대화 비어 있음 확인. 공개 OpenAPI 46개 경로·49개 작업, 관리자 경로 미포함 |
| 프런트 | `frontend/`에서 `npm ci --no-audit --no-fund`와 `npm run build` 성공. 기존 예약 메모 입력의 200자 상한 반영 |

초기 모의 응답에 SDK가 요구하는 modelVersion이 없어 테스트 응답을 보완했다. 첫 전체 실행에서 IP별 집계 열 충돌과 가상 수요 시각 전 조기 판정이 발견됐다. SQL 열 별칭과 대기 조건을 고친 후 전체를 다시 실행했다. 상세 경위는 [개발 기록](DEVELOPMENT_LOG.md)에 있다.

**미검증** · 실제 Google 프로젝트 연결, 과금·크레딧·프로젝트 한도 및 공급자 모델별 응답 호환성은 확인하지 않았다. 실제 키와 유료 호출 없이 테스트했다. 관리자 차단 만료는 DB 시각 조건을 앞당겨 검증했다. 신규 보안 스위트·배포 DB 역할 검증 및 채팅 UI는 후속 범위다.

## Step 2-C · 2026-12-15 · Phase 2 최종 완료

| 항목 | 실제 검증 결과 |
|---|---|
| 백엔드 | PostgreSQL 17, Testcontainers, Java 21에서 `./mvnw clean verify` 67건 통과, 실패·오류·건너뜀 0건. 방문 방식과 변경·취소 위약금 검증 추가. OpenAPI 42개 경로·45개 작업 |
| 프런트 | Node 24에서 `npm ci --no-audit --no-fund`, `npm run build` 성공. TypeScript와 Vite 빌드 통과 |
| 실시간 개입 | 실제 Chromium과 실행 JAR에서 재생을 멈추지 않고 인원·베드 요금, 예약·입실·퇴실, 변경·취소 미리보기 및 확정, Walk-in, 청소 등록과 추적 확인. 시계 전진과 재생 상태 확인 |
| 보조 조회 | 실제 사용자 필터와 사전예약·현장방문 구분, 예약별 위약금·환불, 14일 통계, 사용자 이벤트와 메모 미노출 확인 |
| 충돌 | 프레지덴셜 스위트 검색 후 다른 요청이 먼저 확보해 HTTP 200. 뒤이은 UI 요청 409, 거절 사유 토스트와 실시간 거절 기록, 재생 유지 확인 |
| 추가 조작 | 3인 조건에서 1박 연장·13시 레이트·퇴실 후 다음 날 09시로 이동했다. 인원 변경 시 기본 날짜가 고정되는 문제를 수정한 후 재검증해 얼리 체크인까지 HTTP 200을 확인했다. 390px에서 고객 화면 전체 가로 넘침 0 |
| 회귀 | 기존 Step 2-B 브라우저 검증 통과. 실제 스트림 단절·재연결과 누락 이벤트 복구 포함 |

기본 설정의 전용 개발 서버와 별도 브라우저 컨텍스트를 사용한다. 저장소 루트에서 아래 두 명령을 순서대로 실행한다. 기존 UI 검증과 신규 고객 검증은 독립적으로 실행한다.

```sh
CHROMIUM_PATH=/usr/bin/chromium python3 frontend/tests/workspace.py
CHROMIUM_PATH=/usr/bin/chromium python3 frontend/tests/guest.py
```

AI·외부 배포·다중 서버 부하 및 다른 브라우저는 미검증이다.

## Step 2-B · 2026-12-15 · 통합 UI와 실시간 운영 관찰

로컬 Docker Compose PostgreSQL 17과 Testcontainers, Java 21, Node 24, Python Playwright와 Chromium으로 검증했다. 이번 단계의 신규 업무 조회는 V6 스키마를 그대로 사용한다.

| 검증 | 실행 내용과 결과 |
|---|---|
| 백엔드 | `docker compose up -d --wait` 후 `backend/`에서 `./mvnw clean verify`. 기존 65건과 운영 조회·격리 테스트 1건, **66건 통과, 실패·오류·건너뜀 0건**. 실행 JAR의 OpenAPI 41개 경로, HTTP 작업 44개 확인 |
| 프런트 | `frontend/`에서 `npm ci --no-audit --no-fund`, `npm run build` 통과. `tsc --noEmit --noUnusedLocals --noUnusedParameters` 통과 |
| 접속 및 복원 | 첫 접속 모달 없음. 시계 자동 진행, 인라인 호텔명 저장 후 새로고침 시 동일 토큰·이름 복원, 60배속 재생, 잘못된 토큰 대체, 초기화 취소와 확정 시 토큰 교체 확인. 실제 14일 경계는 기존 DB 테스트로 검증 |
| 시계와 SSE | 일시정지, 배속 1·10·360 선택, +1h·+3h·+6h, 다음 날 09:00과 다음 이벤트, 지정 시각 점프 확인. 스트림을 끊고 별도 요청으로 시설 고장을 발생시켜 재연결 헤더와 누락 경보 수신 확인. 104호 시설 복구가 새로고침 없이 필터된 객실에 반영됨 |
| 화면 연결 | 운영 경보 상세, 25실 객실 맵·검색·정렬, 캘린더 막대 → 예약 상세 → 추적 이력, 예약번호 조회·주체 필터·변경 데이터, 청소 병목 시나리오와 지연 경보 → 추적 이동, 직원 3명과 대기·완료 큐 확인 |
| 반응형 | Chromium 화면 너비 390·1280·1440px에서 5개 화면 이동 및 문서 가로 넘침 없음. 데스크톱과 모바일 캡처 확인. 넓은 표는 내부 스크롤 허용 |

### 브라우저 검증 재실행

기본 가상 시작일과 시드 그룹 1, 청소 직원 2명 설정의 전용 로컬 DB에서 [개발 서버](../README.md)를 기동한다. Python Playwright 및 Chromium이 설치된 환경에서 저장소 루트 기준으로 실행한다. 검증용 브라우저에 새 세션을 생성하고 그 세션의 데이터만 조작한다.

```sh
CHROMIUM_PATH=/usr/bin/chromium python3 frontend/tests/workspace.py
```

기본 주소는 `http://127.0.0.1:5173`이며 `HOTEL_UI_URL`로 변경할 수 있다. Playwright 관리 Chromium을 사용하면 `CHROMIUM_PATH`를 생략한다. 고객 체험·보조 조회·AI 채팅 저장, 외부 프록시 환경과 다른 브라우저는 이 단계의 검증 범위에서 제외했다.

## Step 2-A · 2026-12-14 · 가상 시간·고객·직원·SSE

코드 `a7b0bd7` 기준으로 검증했다. Java 21, Spring Boot 3.5.16, PostgreSQL 17, Flyway V1~V6, JUnit 5, Testcontainers 및 임의 포트의 내장 Tomcat을 사용했다. 기본 DB는 `docker compose config -q`와 `docker compose up -d --wait`로 정상 상태를 확인했다.

**백엔드 `./mvnw clean verify` 65건 통과, 실패 0, 오류 0, 건너뜀 0.** 프런트는 `npm ci --no-audit --no-fund && npm run build`로 TypeScript와 Vite 빌드에 성공했다. Step 2-A에서 UI 코드는 변경하지 않았다.

| 테스트 | 건수 | 주요 결과 |
|---|---:|---|
| HotelIntegrationTests | 44 | 기존 도메인·격리·정산·동시성, 시계 제어, OpenAPI와 점프 제한 |
| SimulationIntegrationTests | 11 | PostgreSQL과 실제 HTTP·SSE로 사용자 개입, 직원, 시계와 재연결 검증 |
| GuestDemandTests | 2 | 같은 시드의 포아송 20,000개 표본 재현, 평균·분산과 가격·재고·즉시 입실 가능성에 따른 선택 변화 |
| PricingTests, SandboxPolicyTests | 3 + 2 | 요금·수용 인원 및 실제 14일 만료·상한 설정 |
| SandboxMigrationTests, HotelFlowApplicationTests | 1 + 2 | 마이그레이션, 기동·DB·접근 통제 |

### 필수 시뮬레이션 검증

1. **시간 점프** — 다음 사건에서 청소 시작, 다음 날 이동 시 15:36 청소 완료 이력, 24시간 추가 이동 시 익일 11시 노쇼 정산을 확인했다. 시드 191의 동일 외부 입력을 한 번에 48시간과 세 구간으로 나눠 진행했을 때 시계 제어 로그를 제외한 정렬된 업무 결과 및 예약 상태가 일치했다. 역행·7일 초과는 400, 5,001건은 409이며 시각과 큐 5,001건이 모두 보존됐다.
2. **직원 한도** — 직원 한 명이 엑스트라 베드 포함 35분 청소 중 다음 객실은 대기했다. 15:36에 첫 완료 후 같은 직원이 다음 작업을 시작했다. 고객이 도착한 호실을 우선 배정했다. 시드 1234의 프리셋에서는 3실 지연 퇴실 후 청소 2명과 프런트 1명의 대기·지연·해소를 확인했다.
3. **USER 예약 보호** — 가상 고객이 실제 사용자의 예약을 취소하거나 퇴실시키지 않았다. 보장 만료는 SYSTEM 노쇼, 미퇴실은 점유를 유지한 채 지연으로 기록했다.
4. **무중단 개입** — `RUNNING`에서 가상 수요 처리와 실제 HTTP 예약·Walk-in·취소·입실·퇴실·연장을 실행했다. 여섯 요청의 동시 성공, 동일 호실 추가 요청 409, 점유와 재실 불일치 0건, 이후 자동 전진을 확인했다. 1실만 열어 사용자와 큐의 가상 Walk-in 도착 순서를 바꾼 두 경우 모두 최초 도착자만 입실했고 결제는 각 1건이었다. 1·10·60·360배속 각각에서 실제 정산 구간과 가상 경과 시간의 비율이 일치했다. 비활성 시계는 복귀 시 공백을 재생하지 않았다.
5. **실행 주체와 스트림** — 예약 추적의 업무별 실행 주체 및 SSE의 USER·VIRTUAL_GUEST·VIRTUAL_STAFF·SYSTEM을 검사했다. 200건이 넘는 병목 이력을 처음부터 순번 공백 없이 받았다. 연결 단절 중 발생한 업무를 마지막 ID 이후부터 대조했다. 타 샌드박스 ID 400, 연결 초과 429, 이름·메모 미노출, 하트비트, 유휴 종료·슬롯 반환, 초기화 시 구독 종료를 확인했다.

### 실행 JAR 추가 검증

- 기본 설정의 로컬 8090 서버에서 `/v3/api-docs` 38개 경로와 HTTP 작업 41개를 확인했다. `seed=42`, 초기 이력 1그룹, 프리셋과 7일 점프를 실행했다. 마지막 단일 측정에서 초기 생성 429ms, 점프 8.28초였다. 성능 보장값은 아니다.
- 초기 이력을 포함해 **업무 로그 1,629건**의 연속 순번과 가상 시각 비역행을 확인했다. USER 3, VIRTUAL_GUEST 1,225, VIRTUAL_STAFF 218, SYSTEM 183건이다. 청소 등록·시작·완료는 각각 63건이었다. SSE `after=1626`으로 1,627~1,629를 수신했고 동일 시드 초기화로 다시 RUNNING이 됐다. 업무 로그 건수와 DES 큐 소비 건수는 다르다.
- 기본 IP 한도에서 네 연결을 열고 다섯 번째는 HTTP 429를 확인했다. 이후 한 스트림만 유지했다. 일반 요청 없이 실제 65.59초 동안 하트비트 6회, 시계 66회, 업무 51건을 받았다. 첫 시계에서 마지막까지 가상 3,905.46초가 흘러 60초 활동 구간 이후에도 SSE가 자동 진행을 유지함을 확인했다.
- 외부 프록시·다중 서버 부하, 장기 운영, 브라우저 탭 UI와 임의의 외부 입력 전체 자동 재생은 이번 검증에 포함하지 않았다.

## Phase 0 · 2026-12-14 · F00

대상은 `main` 기준 커밋 `6c0720e` 위의 Phase 0 작업본이다. Linux x86-64, Temurin JDK 21, Maven Wrapper 3.9.11, Node 24.22.3, npm 11.19.1, Docker Compose 2.40.3, PostgreSQL 17.12에서 실행했다. Gemini·관리자 키는 사용하지 않았다.

| 검수 | 실행 및 확인 내용 | 결과 |
|---|---|---|
| DB | 루트 `docker compose config -q`, `docker compose up -d`, `docker compose ps` | 통과. postgres healthy, 호스트 루프백 5432 |
| Flyway | 빈 볼륨에서 V1 적용 후 `public.flyway_schema_history` 조회, 기존 볼륨에서 재기동 | 통과. version 1, create hotel schema, success=true 1건 유지, pending 0 |
| 백엔드 | `backend/`에서 `./mvnw clean verify`, Surefire 결과와 실행 JAR 확인 | 통과 2, 실패 0, 오류 0, 건너뜀 0 |
| 테스트 내용 | `migrationsAppliedAndDatabaseReachable`, `anonymousAccessLimitedToHealthRead` | 실제 PostgreSQL에서 헬스 UP 및 마이그레이션 검증. POST health와 익명 관리자 GET은 403 |
| 프런트 | `frontend/`에서 `npm ci` 후 `npm run build` | TypeScript 검사 및 Vite 프로덕션 빌드 통과. 별도 프런트 단위 테스트 스위트는 없음 |
| 실행 | `./mvnw spring-boot:run`, `npm run dev`, 8090과 5173에서 GET /api/health | 직접·프록시 모두 HTTP 200, `{"status":"UP"}`. 직접 GET /api/ops-admin/status는 403 |
| 브라우저 | Headless Chromium에서 1280×830, 375×740으로 새로고침 | 제목·연결 성공·SVG 로드 확인, 가로 넘침 없음 |
| 장애 복구 | 전용 DB에서 `docker compose stop postgres` 후 연결 다시 확인, `docker compose up -d --wait` 후 다시 확인 | 최초 시간 초과를 [수정](DEVELOPMENT_LOG.md)하고 재실행 통과. API 503 DOWN → 200 UP, 화면 실패 → 성공, 서버 재시작 불필요 |
| 재설치 | Compose 종료 후 기존 볼륨으로 재기동, 클라우드 설치 스크립트 재실행 | 통과. 기존 .env 동일, Maven 검증·npm 빌드 통과. 로컬 btree_gist 1.7 제공 확인 |
| 문서·비밀 점검 | 기준 문서 11개와 AGENTS.md의 로컬 링크, Git 후보 파일과 무시 규칙, `git diff --check` | 링크 57개 유효. 후보 34개에서 키·암호 패턴 미검출. .env와 생성물 제외 확인 |
| AI 설정 초안 | Spring Boot Binder로 설정 미입력과 가상 모델·단가 입력을 각각 검사 | 통과. 빈 단가와 명시적 0 구분, 유료·무료 경로별 모델과 입력·출력 단가 매핑, 서버 정책과 체험자 기본 모드 분리 확인. 외부 호출 없음 |

실행 명령과 API·마이그레이션 조회는 [README](../README.md)에 있다. 장애 복구는 개인 전용 개발 DB에서만 수행한다. 클라우드 초안의 게시 및 새 인스턴스 복원, 실제 외부 API·배포, 당시 Phase 1~4 항목은 미실행이었다.

## Phase 1 최종 · 2026-12-14 · Step 1-A·1-B

`work` 브랜치의 코드 `ea9f0b2`에서 `docker compose up -d --wait`, 백엔드 `./mvnw clean verify`와 프런트 `npm ci --no-audit --no-fund && npm run build`를 검증했다. 클라우드의 기본 npm 캐시에서 ENOENT가 발생해 기존 작업공간 캐시 `/workspace/scratch/npm`을 지정한 뒤 설치와 TypeScript·Vite 빌드가 통과했다.

| 테스트 | 결과 |
|---|---|
| HotelIntegrationTests | PostgreSQL 17.12 Testcontainers, Flyway V1~V5, MockMvc 포함 41건 |
| SandboxMigrationTests | 별도 PostgreSQL에서 V3 데이터 생성 후 V5까지 업그레이드 1건 |
| SandboxPolicyTests | 기본 336시간·100개, 최소 상한과 잘못된 설정 2건 |
| PricingTests | 요금 경계 3건 |
| HotelFlowApplicationTests | Compose DB 헬스·마이그레이션·접근 제어 2건 |
| **전체** | **49건 통과, 실패 0, 오류 0, 건너뜀 0** |

기존 [필수 정합성 시나리오](#필수-정합성-시나리오) 10개를 포함한다. 다음 항목도 통과했다.

- **세션** — 32바이트 난수와 DB 해시 저장, 생성 및 복원 후 정확히 336시간 유지, 가상 시각 15일 전진과 실제 만료의 분리, 만료 즉시 거부, 만료 전후의 V3 데이터 이전을 검증했다. 서버 시간을 기다리는 대신 테스트 DB의 마지막 활동과 만료 시각을 경계에 맞췄다.
- **초기화** — 이전 토큰 철회와 연관 행 삭제, 다른 세션 보존, 새 시드 이력 7건, 초기화 중 시드 실패 시 기존 세션과 예약 복구를 확인했다.
- **상한** — 통합 테스트 상한 3개에서 재접속한 세션 보존, 만료분 우선 삭제, 동시 발급 8건 중 3개만 유효함을 확인했다. 상한을 1로 낮춘 뒤 정리 메서드를 실행해 최신 1개만 유지되는지도 확인했다.
- **예약** — 임시 호실의 Walk-in 침범을 막았다. 101호 고장과 102호의 후속 예약이 겹친 상황에서 103호로 배정했다. 가명·메모 저장과 추적 원문 제외, 이전 요청 키로 재전송 시 중복 결제 방지, 한국어 오류 및 두 검색 경로를 확인했다.
- **운영 조회** — 입퇴실·노쇼·무단 지연, 시설·청소 경보 발생과 해소, 직원 업무·가용 시각, 주체·상태·층·기간 필터, 조회 범위 제한과 교차 세션 차단을 검증했다. 자정 퇴실 및 다음 날 환불 사례의 일별 점유율은 4% → 0%, 순매출은 200,000원 → −100,000원, 예약 생성일 취소율은 50%였다.

### 실제 Swagger UI와 HTTP 검증

- 최종 실행 JAR에서 Headless Chromium으로 30개 경로의 HTTP 작업 33개를 확인했다. Swagger UI에서 생성 → Authorize → 현재 세션 → 예약 → 체크인 → 체크아웃 → 청소 → 추적 → 시각 전진 → 직원 → 일별 통계 → 요약 → 초기화까지 12건이 HTTP 200을 반환했다. 별도 HTTP로 초기화 전 토큰 401, 새 토큰 200을 확인했다.
- 호실 생략 시 RESERVED → ROOM_HELD → PAYMENT → ROOM_ASSIGNED → CHECK_IN → CHECK_OUT → CLEANING_QUEUED 순서를 확인했다. 청소 대기 등록은 SYSTEM이 수행했다.
- `X-Sandbox-Token`으로 701호 동시 예약 12건을 3회 반복했다. 매회 HTTP 200 한 건, 409 열한 건이었다. 매회 성공 키를 12번 동시 재전송해도 해당 예약의 결제는 한 건이었다. 브라우저와 이 부하 확인은 JUnit 건수에 포함하지 않았다.

## Phase 1 최초 검증 기록 · 2026-12-14 · V3 기준

루트에서 `docker compose up -d --wait`, backend에서 `./mvnw clean verify`, frontend에서 `npm ci --no-audit --no-fund && npm run build`를 실행했다.

| 검증 대상 | 결과 |
|---|---|
| HotelIntegrationTests | Testcontainers 1.21.4의 PostgreSQL 17.12에 Flyway V1~V3 적용, 24건 통과 |
| PricingTests | 비수기·주말·시즌 전환과 잘못된 날짜·인원 3건 통과 |
| HotelFlowApplicationTests | 기존 Compose DB에 V3 적용, 헬스·기본 접근 통제 2건 통과 |
| 합계 | **29건 통과, 실패 0, 오류 0, 건너뜀 0**. 실행 JAR와 프런트 TypeScript·Vite 빌드 성공 |

### 필수 정합성 시나리오

| 번호 | 대표 테스트 | 확인 결과 |
|---|---|---|
| 1 | lastAvailableProductAllowsOneWinner | 마지막 객실의 동시 요청에서 확정·배정·모의결제 각 1건 |
| 2 | postgresExcludesOverlappingRoomPeriodsEvenOnDirectInsert, dirtyAndCleaningBlockCheckInUntilWorkerFinishes | 직접 중복 INSERT 거부, DIRTY 및 CLEANING 입실 거부, 청소 완료 후 성공 |
| 3 | seasonalWeekendExtraBedAndCapacity | 성수기 금·토·일 디럭스 더블 3인 753,000원, 4인 거부, 청소 35분 |
| 4 | cancellationRestoresCapacityAndNeverChargesOrRefundsTwice, freeAndNonRefundablePolicyUseSnapshots | 704,000원 중 544,000원 환불, 160,000원 보존. 배정과 예정 사건 해제, 중복 원장 0건, 무료·환불 불가 분기 확인 |
| 5 | walkInCannotTakeFutureAllocation | 미래 확보와 겹치는 2박 거부, 충돌 없는 1박 즉시 입실 |
| 6 | unauthorizedDelayKeepsOccupancyAndDefersCleaning | 기존 점유·지연 요금 유지, 다음 입실 차단, 실제 퇴실 후 청소 및 재입실 |
| 7 | extensionFailsAtomicallyThenMoveAndExtendSettlesDifference | 연장 실패 후 기존 예약 유지. 대체 객실로 이동·연장, 등급별 차액 추가 결제와 환불 |
| 8 | guaranteeIsExclusiveAtElevenAndRecoveryUsesANewAssignment | 익일 10:59 입실 허용, 11:00 미도착 노쇼. 첫 박 보존·132,000원 환불, 복구 1회 한정 |
| 9 | bearerScopeAndTtlAreEnforcedAtTheApiAndDatabase | 타 세션 조회·변경 차단, 같은 호실 별도 확보, 실제 만료 후 한쪽만 정리 |
| 10 | userAndVirtualGuestContendForSameRoom, neitherActorHasPriorityOrValidationExemptions | USER와 VIRTUAL_GUEST의 701호 경합에서 한 건만 승인. 순서별 반대 주체 거절과 공통 정원 검사, 이후 만료 사건 진행 |

추가 검증은 시드 재현성, 입실 대기 손님 노쇼 방지, 청소 직원 2명 경합, 시간대별 추가 요금, 레이트 충돌 롤백, 변경 스냅샷, 시설 알림, API 미리보기와 처리 이력 등을 포함한다.

### 실제 서버와 브라우저

- Headless Chromium에서 Swagger UI의 작업 27개를 확인했다. Try it out으로 샌드박스 생성 → Authorize → 예약 → 체크인 → 체크아웃 → 청소 조회 → trace → 가상 시간 전진을 수행했다. 모두 HTTP 200이었다.
- 원 예약의 WAITING 작업을 확인했다. 이력에는 RESERVED → ROOM_ASSIGNED → PAYMENT → CHECK_IN → CHECK_OUT → CLEANING_QUEUED가 순서대로 남았다. 마지막 단계는 SYSTEM, 앞 단계는 USER였다.
- 새 샌드박스마다 HTTP 요청 12건이 동시에 마지막 701호를 요청하도록 3회 반복했다. 매회 200 한 건, 409 열한 건이었다. 성공한 키를 12회 동시 재전송해도 결제는 한 건이었다. 이 추가 확인은 JUnit 수에 포함하지 않았다.

## 단계별 검수 이력

| 단계 | 필수 증거 | 해당 단계 결과 |
|---|---|---|
| 0 | 초기 기동과 DB 장애 복구 | 위 Phase 0 기록 |
| 1 | Step 1-A 정합성 10개 시나리오, Step 1-B REST·세션·운영 조회, 실제 DB와 Swagger | 49건 및 Swagger 흐름 통과 |
| 2-A | DES·자율 고객 및 직원·SSE·무중단 개입 | 전체 백엔드 65건 통과 |
| 2-B | 호텔명 편집, 운영 화면 5종, SSE와 시간 제어 | Chromium 검증과 두 빌드 통과 |
| 2-C | 고객 체험 탭, 보조 조회 및 충돌 복구 | 통과 |
| 3-B | 읽기 도구 감사, 업무 DB 무변경, 타 세션 격리, 관리자 방어, 동시 비용 예약과 전환 9종 | 통과 |
| 3-C | 운영 채팅, 현황, 범위·근거·Markdown 방어 | 로컬 및 무료 Gemini 통과 |
| 4-A | 4개 시나리오 실측, 컨테이너와 호스팅 설정 | 로컬 통과 |
| 4-B | 전체 기본 테스트·빌드와 브라우저 회귀, 문서와 비밀값 검수 | [최종 통합 검수](#step-4-b-최종-통합-검수) 통과 |
| 별도 검수 | 임의 외부 입력 전체 기록·재생, 실제 호스팅·프로젝트 한도·유료 청구 | 미실행 |

## 동시 개입 검수

**F03, F05~F08, N02~N03, N06~N07** — Step 2-A에서 실제 자동 진행과 HTTP·SSE 개입을 검증했다. 위의 필수 시뮬레이션 검증에 실행한 범위를 기록했다. 아래는 확장 검수 절차와 기대 결과다. 실행 범위는 [최종 체크리스트](#step-4-b-최종-통합-검수)와 구분한다.

전용 PostgreSQL에서 같은 샌드박스의 실제 HTTP 세션과 DES 작업자를 동시에 실행한다. 시계를 재생 상태로 두고 SSE를 구독한다. 시드, 배속, 명령별 접수 가상 시각·순번·요청 키와 실행 전후 DB 상태를 기록한다. 다른 샌드박스도 구독해 이벤트가 섞이지 않는지 확인한다.

| 시나리오 | 자극 | 통과 조건 |
|---|---|---|
| 동일 검증 경로 | 같은 초기 상태에서 `USER`와 `VIRTUAL_GUEST`가 정원 경계·재고 부족·동일 날짜와 인원으로 각각 예약을 요청한다. | 두 호출이 같은 서비스와 검증 로직을 통과한다. 주체 외 조건이 같으면 견적·승인 여부·거절 사유가 같다. 사용자 전용 우회가 없다. |
| 마지막 객실 경합 | 같은 상품·기간의 잔여 1실에 사용자와 가상 고객의 요청을 동시에 보낸다. 접수 순서를 바꾸어 반복하고 성공 요청을 재전송한다. | 행 잠금과 배정 구간 제약을 확인한다. 확정·활성 배정·모의결제는 각 1건, 겹치는 배정은 0건이다. 다른 요청은 충돌로 기록되며 사용자 요청이 거절되면 HTTP 409다. 재전송은 추가 효과가 없다. |
| 연장과 신규 배정 | 다음 예약의 확보 구간과 겹치도록 기존 투숙객의 숙박 연장과 신규 예약을 경합시킨다. | 동일 객실 외에 대안이 없을 때 두 요청 중 하나만 성공한다. 거절된 연장은 기존 퇴실 시각·가격을 유지한다. 객실당 동시 점유는 최대 1건이며 실패한 명령의 청구는 0건이다. |
| 청소 병목과 실시간 추적 | 모든 청소 직원이 작업 중일 때 사용자가 퇴실하고 다음 가상 고객이 도착하도록 한다. 대체 가능한 객실은 없게 한다. | 새로고침 없이 SSE에 퇴실(`USER`), 대기 등록(`SYSTEM`), 도착(`VIRTUAL_GUEST`), 지연 판정(`SYSTEM`), 청소 시작·완료(`VIRTUAL_STAFF`)가 나타난다. 대기 중 입실과 직원 중복 배정은 0건이다. |
| 추적과 재연결 | 위 시나리오에서 SSE를 끊고 마지막 순번으로 재연결한다. 로그·이력·SSE를 대조한다. | 동일 사건의 실행 주체·순번·원인·결과가 일치한다. 주체 누락, 타 샌드박스 노출, 재생 후 누락·중복 표시가 없다. 예약 ID가 없는 거절도 요청별로 추적된다. |
| 운영 지속과 재현 | 경합 직후 자동 운영을 그대로 두고 미리 예약한 다음 고객·직원 사건까지 관찰한다. 같은 외부 입력을 기록된 순서로 재생한다. | 강제 정지·배속 변경·수동 재개 없이 가상 시각이 전진하고 두 후속 사건이 각각 한 번 처리된다. 재생 결과에서 업무 상태·주체·승패가 일치한다. |
| 최소 UI | 고객 체험 모달에서 조건 입력 후 예약과 Walk-in을 각각 시도하고 내부 처리 과정을 연다. | 주요 동작은 1~2클릭, 각 확정 버튼은 1클릭·업무 요청 1건이다. 별도 홍보 홈페이지·결제창·카드번호 입력 없이 결과와 운영 영향을 확인한다. |

## 실행마다 복사할 기록

- 날짜 / Phase / 요구사항 ID / 커밋과 작업본 차이 / 담당
- 환경·버전 / 마이그레이션 / 시드와 가상 기준 시각 / 실제 기준 시각
- 사전 조건 / 명령과 요청 / 기대 HTTP·화면·DB 상태 / 실제 결과
- 실행 건수 / 통과 / 실패 / 예상 실패 / 건너뜀 / 미실행과 이유
- 증거 경로(비밀 제거) / 재현 절차 / 결함 원인과 조치 / 재검증 / 다음 단계 진입 여부

## Gemini 모델 동기화와 앱 예산 · 2026-12-21

- 로컬 PostgreSQL과 Testcontainers에서 `./mvnw -o clean verify` 159건 통과. `npm ci --prefer-offline --no-audit`와 `npm run build` 통과.
- GeminiCatalogTests에서 실제 SDK와 모의 HTTP 서버로 두 페이지 병합, 단가 미승인 모델 거부, 기존 선택의 지원 중단과 복구, 빈 목록 시 이전 결과 유지, 무료 경로 분리를 확인했다. AiSecurityIntegrationTest는 전환 한도 도달 시 사용 가능한 앱 예산이 0인지 확인한다.
- 첫 실행에서 테스트 DB 종료 후 남은 예약 작업의 연결 오류가 있어 AiIntegrationTests 종료 시 Spring 컨텍스트도 정리했다. 실제 유료 답변 생성과 EC2 배포는 수행하지 않았다.

## Gemini 가격 자동 확인 · 2026-12-21

- PostgreSQL 및 Testcontainers로 `./mvnw -o clean verify` 164건 통과. `npm ci --prefer-offline --no-audit`와 `npm run build` 통과.
- GeminiPricingTests는 표준 표와 Batch 분리, 중복 표·불명확한 값·화폐·단위 변경 차단, 날짜·입력 구간, 신규 선택·변경·누락 및 48시간 만료를 검사한다. AiIntegrationTests는 송신 전 가격 변경 시 선점 해제, 송신된 요청의 기존 단가 정산과 다음 선점액을 실제 DB로 검증한다.
- 별도 로컬 실행으로 모델 목록과 공개 가격표를 조회했다. 당시 Standard 단가 11쌍을 판독했고 무료로 설정한 모델을 유료 경로에서 제외해 유료 10개·무료 1개, 대기 7개로 분류했다. `gemini-helium`은 입력 $1.50, 출력 $7.50/100만 토큰이고 `gemini-4-helium`은 정확히 일치하는 표가 없어 대기했다. 이는 해당 시점·프로젝트의 조회 결과다. 실제 유료 답변 생성, 모델별 도구 호환성 및 EC2 실행은 검증하지 않았다.

## F10 유료 모델 단가 상한

2026-12-21 · 백엔드 `./mvnw -o clean verify` 166건 통과, 실패·오류·건너뜀 0건. 프런트엔드 `npm ci --prefer-offline --no-audit` 및 `npm run build` 통과.

- `GeminiPricingTests.bothStandardPricesMustStayWithinInclusiveLimits`에서 입력 $3.00, 출력 $15.00 경계를 허용하고 한쪽만 $0.000001 초과해도 제외했다. 인상 후 가격표 조회 실패 시 차단을 유지하고 인하 후 다시 허용했다.
- `AiIntegrationTests.overLimitSelectionCannotReserveOrDispatchEvenFromSavedPreference`에서 저장된 카본을 선택 목록에서 제외하고 명시적인 설정 요청을 HTTP 400으로 거절했다. 무료 모의 요청만 1건 전송됐고 PostgreSQL의 유료 사용 행, 사용액 및 선점액은 모두 0이었다.
- 별도 로컬 확인에서 Google 모델 목록과 공식 가격표를 조회했다. 해당 프로젝트에서 유료 9개, 무료 1개, 단가 확인 대기 7개로 분류했다. `gemini-4-carbon`은 100만 토큰당 $4/$20으로 제외됐고 `gemini-4-neon`은 $3/$15로 허용됐다. 실제 과금되는 답변 생성은 실행하지 않았다.
- `refreshedPriceRevokesUnsentTicketButDoesNotRepriceDispatchedUsage`에서 선점 후 상한을 넘으면 송신을 중단하고 선점액이 0으로 복구됨을 확인했다. 기존 송신분은 당시 단가로 정산했다. 설정 바인딩과 이 검증을 보강한 뒤 전체 166건을 다시 통과했다.

## F06·F10 운영 경보 말풍선과 모델 목록

2026-12-21 · `./mvnw -o clean verify` 166건 통과(실패·오류·건너뜀 0건). `npm ci --prefer-offline --no-audit`와 `npm run build`로 TypeScript 검사와 Vite 빌드 통과.

- 격리한 PostgreSQL 17과 키 없는 Spring API, Vite, Chromium으로 `frontend/tests/workspace.py` 통과. 다른 탭에서 말풍선을 열어 검색 조건 유지, SSE 시설 고장 해제 반영, Esc·외부 클릭 닫기, 전체 보기 이동, 390·1280·1440px 화면 경계를 확인했다.
- `frontend/tests/ai.py` 통과. 모의 상태에 단가 미확정 모델을 추가하고 기존 선택으로 설정해 선택기·툴팁에서 이름이 사라지고 재선택이 가능한지 확인했다. 하단 입력 바에서 검증된 유료 4개와 무료 1개를 모드별로 확인했다. 해당 개수는 테스트 설정 기준이다.
- 별도 Chromium 점검에서 모바일 예약번호의 프로세스 추적 이동과 같은 화면 내 전체 보기, 닫기 버튼, 경보가 없는 응답의 빈 상태를 확인했다. 유료 API와 운영 서버는 사용하지 않았다.

## 크리스마스이브 매출 비교

2026-12-21 · F07·F09. 사용자가 제공한 두 날짜의 결제·환불액을 테스트용 PostgreSQL 일별 집계에 넣었다. 실제 Gemini 요청은 보내지 않았다.

- `AiIntegrationTests`에서 “12월 24일 매출 → 이전날짜와 비교”를 호출했다. 23일 4,743,000원, 24일 2,481,600원으로 **2,261,400원(47.7%) 감소**를 확인했다. 모델 요청은 0건이었다. 전날 기록이 없는 경우와 0원인 경우를 구분하고 “그날”을 다시 물으면 24일의 최신 값을 조회했다.
- 모의 Gemini 연동으로 “왜그렇지? 크리스마스이브잖아”에 이틀치 통계를 전달했다. 감소액, 합계 7,224,600원, 일평균 3,612,300원은 통과했고 임의 금액 999,999원은 가려졌다. 역순으로 조회한 두 날도 같은 결과가 나왔다. 다음 요청에서 24일만 조회하면 이전 차액을 인정하지 않았다.
- `RevenueComparisonTests`에서 겹치는 기간, 길이가 다른 기간의 일평균, 음수 반올림, 기준값 0 이하의 증감률과 구성비를 검증했다. TypeScript·Vite 빌드와 React 근거 표시의 원화 및 백분율 렌더링을 확인했다.
- 첫 검사에서 로컬 PostgreSQL 연결 거부로 앱 기동 테스트 2건이 실패했다. `docker compose up -d --wait postgres` 후 `./mvnw -o clean verify` 재실행 결과 172건 통과, 실패·오류·건너뜀 0건. 프런트엔드는 `npm ci --prefer-offline --no-audit` 및 `npm run build` 통과.

## 숙박일별 객실 매출

2026-12-21 · F07·F09. 외부 Gemini 키 없이 로컬 PostgreSQL 17과 모의 모델로 검증했다. 배포판의 실제 숙박 금액은 이 결과로 추정하지 않는다.

| 검증 | 결과 |
|---|---|
| 백엔드 `./mvnw -o clean verify` | 176건 통과, 실패·오류·건너뜀 0건. 첫 전체 실행에서 테스트용 컨테이너 종료 뒤 남은 정기 작업의 DB 접속 로그를 확인했다. `HotelIntegrationTests` 종료 시 Spring 컨텍스트를 닫도록 수정했고 최종 재실행에서 오류 로그가 없었다. |
| 숙박일, 재고와 수납 | 3인 3박 선결제 430,000원은 예약 시 객실 매출 0원, 금·토·일 각 150,000원·150,000원·130,000원. 자정 직전·정각, 48시간 점프, 타 호텔 미노출, 취소와 다음 날 환불, 조기 퇴실 미사용 박, 연장과 얼리·레이트 요금을 확인했다. |
| 미입실 보장 및 통계 | 익일 10시 59분 입실은 첫 숙박일에 반영했다. 11시 노쇼는 위약금으로 분리했다. 2박 객실 매출 220,000원, ADR 110,000원, 25실 기준 RevPAR 4,400원을 월·분기·연도 합계에서 확인했다. |
| 과거 합성 통계 | 동일 시드 초기화와 이력 복원 테스트 통과. 별도 임시 DB에서 호텔 10개, 3,620행을 복사한 후 신규 분류 열만 비워 최종 JAR을 다시 기동했다. 전체 행 대조에서 누락 0건, 불일치 0건이었다. |
| AI | 미마감 100,000원에서 자정 마감 후 객실 매출 100,000원으로 전환, 날짜 후속 질문과 최고·최저일에서 오늘 제외를 확인했다. 두 기준이 다른 테스트 자료에서 24일 객실 매출 2,600,000원과 순수납액 2,481,600원을 구분하고 전날 대비 감소액 2,143,000원과 2,261,400원을 각각 확인했다. |
| 웹 | `npm ci --prefer-offline --no-audit`, `npm run build` 통과. 키 없는 로컬 서버에서 Chromium으로 `tests/statistics.py`, `ai.py`, `guest.py`, `workspace.py` 통과. 최종 JAR로 마감 전 표시, 7일 예약액, 단일 기간·반응형 화면과 상세 지표를 다시 확인했다. |

실제 Gemini 응답과 EC2 운영 DB 이관은 검증 범위에 포함하지 않았다. 운영 반영 전후 확인 사항은 [인수인계](HANDOFF.md)에 기록했다.
