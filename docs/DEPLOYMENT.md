# 실행과 배포 계획

## 개발 환경

로컬 절차는 [README](../README.md)를 따른다. PostgreSQL만 Compose로 실행하며 127.0.0.1에 바인딩한다. 루트 `.env`를 Compose와 `backend/`에서 실행하는 Spring Boot가 함께 읽는다. 셸 환경변수가 우선한다. 로컬 설정은 따옴표 없는 단순 `KEY=value` 한 줄 형식을 사용한다. Vite는 개발 프록시에 SERVER_PORT만 읽는다. 비밀에 `VITE_` 접두사를 붙이지 않는다.

| 설정 | 기본값 또는 예시 | 사용 시점 |
|---|---|---|
| POSTGRES_HOST | 127.0.0.1 | 백엔드에서 접근할 DB 호스트 |
| POSTGRES_PORT | 5432 | Compose 호스트 포트와 JDBC 접속 포트 |
| POSTGRES_DB, POSTGRES_USER | 각각 hotel_flow | 전용 로컬 DB 및 사용자 |
| POSTGRES_PASSWORD | 기본값 없음, 필수 | 로컬 전용 무작위 값. 기존 볼륨은 최초 생성 시의 암호를 유지한다 |
| SERVER_PORT | 8090 | 백엔드와 Vite 프록시. 변경 후 둘 다 재시작한다 |
| SPRING_DATASOURCE_URL, SPRING_DATASOURCE_USERNAME, SPRING_DATASOURCE_PASSWORD | 배포 대상에서 주입 | 관리형 DB의 TLS 검증 JDBC URL과 역할별 자격증명으로 로컬 설정을 대체 |
| HOTEL_INITIAL_TIME | 2026-06-18T15:00:00 | 새 샌드박스의 서울 가상 시각. Swagger 기본 예시는 이 날짜를 사용한다 |
| HOTEL_SEED_GROUPS | 1 | 0~3. 그룹당 예약 이력 7건. 0이면 운영 이력과 초기 판매 중지 없음 |
| hotel.simulation.auto, hotel.simulation.guests | true, true | 자동 시계 및 가상 고객 생성. 고정 시계 테스트에서만 비활성화 |
| hotel.simulation.tick-ms | 1000 | 자동 진행 스케줄러 대기 간격(ms) |
| hotel.simulation.stream.per-ip, total | 4, 100 | IP별·서버 프로세스별 동시 SSE 상한 |
| hotel.simulation.stream.poll, heartbeat, idle, lifetime | 500ms, 10s, 120s, 30m | 조회 간격, 하트비트, 유휴와 최대 연결 시간 |
| HOTEL_HOUSEKEEPERS | 2 | 청소 직원 수(1 이상). 프런트 1명 별도 |
| hotel.sandbox.ttl | 14d | application.yml의 슬라이딩 만료 기간. 기존 HOTEL_TTL_MINUTES 설정은 더 이상 사용하지 않는다 |
| HOTEL_MAX_ACTIVE_SANDBOXES | 100 | hotel.sandbox.max-active. 1 이상이며 모든 인스턴스에서 같은 값을 사용한다 |
| HOTEL_CLEANUP_MS | 600000 | 만료 및 상한 초과 정리 주기(ms). 발급·초기화 때도 정리 |
| GEMINI_PAID_API_KEY, GEMINI_PAID_MODEL | 비어 있음 | 유료 프로젝트 전용 키와 허용 모델 코드 |
| GEMINI_PAID_INPUT_USD_PER_MILLION_TOKENS, GEMINI_PAID_OUTPUT_USD_PER_MILLION_TOKENS | 비어 있음 | 유료 모델의 입력·출력 100만 토큰당 보수적 USD 단가. 둘 다 양수여야 한다 |
| GEMINI_FREE_API_KEY, GEMINI_FREE_MODEL | 비어 있음 | 무료 프로젝트 전용 키와 허용 모델 코드 |
| GEMINI_FREE_INPUT_USD_PER_MILLION_TOKENS, GEMINI_FREE_OUTPUT_USD_PER_MILLION_TOKENS | 비어 있음 | 무료 모델의 입력·출력 100만 토큰당 USD 단가. 무료 조건 확인 후 각각 0을 명시한다 |
| AI_ROUTING_MODE | PAID_FIRST | FREE_FIRST, PAID_ONLY도 허용 |
| AI_PAID_SWITCH_THRESHOLD_USD | 8.00 | 서버 전체 전환 기준. 값이 유효하지 않으면 유료 차단 |
| AI_KRW_PER_USD | 1500 | 원화 표시용 추정 환율, 실시간 환율이 아님 |
| AI_SESSION_LIMIT | 20 | 샌드박스별 질문 상한 |
| AI_IP_DAILY_LIMIT, AI_DAILY_LIMIT | 100, 1000 | UTC 일별 IP·전체 상한. 질문과 외부 호출 수에 각각 적용 |
| AI_MAX_OUTPUT_TOKENS | 1024 | 회차당 최대 출력, 1~8192 |
| OPS_ADMIN_KEY | 비어 있음 | 서버 전용 고강도 비밀. 미설정 시 관리자 접근 차단 |

키와 모델 코드, 경로별 입력·출력 단가가 모두 유효해야 해당 외부 경로가 활성화된다. 빈 값이면 규칙 기반 요약을 사용할 수 있다. 로컬 DB가 준비되지 않으면 `docker compose ps`, 포트 충돌, 기존 볼륨과 계정 일치 여부부터 확인한다. 자동으로 볼륨을 삭제하지 않는다. 클라우드의 JRE 전용 환경은 설치 스크립트가 JDK 21과 Maven 프록시·CA 설정을 별도로 준비한다.

## 0원 목표 배포안 (미배포)

SSE 경로는 프록시 버퍼링을 끄고 10초 하트비트가 통과하도록 타임아웃을 설정한다. 앱의 IP 한도는 연결 상대 주소 기준이다. 역방향 프록시 뒤에서는 사용자들이 같은 주소로 보일 수 있으므로 배포 전에 신뢰할 프록시와 전달 헤더 처리를 검증한다. 연결 상한은 서버 프로세스별로 적용된다. [실시간 구독 설정](SIMULATION.md#sse-구독과-복구)을 참고한다.

후보 조합은 Cloudflare Pages 정적 프런트, Render 무료 웹 서비스의 Java 21 백엔드, Neon 무료 PostgreSQL이다. 월 사용량·지역·슬립·콜드 스타트·빌드 시간·동시 연결·SSE 허용 시간과 카드 요구 조건을 배포 당일 재확인한다. 무료 한도를 넘길 수 있으면 자동 과금 없이 중지하는 구성을 선택한다.

1. 전용 DB와 역할을 만들고 TLS 인증서 검증을 켠다. `btree_gist` 지원, 연결 풀 상한과 Flyway DDL 권한을 확인한다. 배포 전 백업하고 별도 마이그레이션 실행 후 애플리케이션은 최소 권한으로 연결한다.
2. Java 21 빌드 환경에서 폐기 가능한 검증 DB로 `./mvnw clean verify` 후 실행 JAR를 배포한다. 플랫폼 지정 포트를 SERVER_PORT에 연결하고 헬스 경로를 `/api/health`로 설정한다. 사용자 트래픽 전 200 UP을 확인한다.
3. Node 24에서 `npm ci && npm run build` 후 `frontend/dist`를 게시한다. 토큰은 `X-Sandbox-Token` 헤더로 보낸다. 기존 Bearer 인증은 호환용이다. 배포 전 Swagger UI와 명세의 공개 범위를 제한한다. 개발용 Vite 프록시는 번들에 포함되지 않는다. 동일 출처의 `/api/*`를 백엔드에 전달하는 HTTPS 프록시를 별도로 구성하고 쿠키·CSRF·SSE 스트리밍·버퍼링 해제를 검증한다. 관리자 경로는 공개 프록시에서 제외한다.
4. 무료 인스턴스가 잠들면 가상 시계도 멈춘다. 재시작 시 만료 정리와 SSE 재접속을 시험한다. 외부 AI는 기본적으로 끈다. 과금 없는 시연에는 규칙 요약 또는 조건을 확인한 무료 전용 후보만 사용한다. 롤백은 직전 호환 JAR·정적 번들을 사용하고 스키마는 새 마이그레이션으로 교정한다.

## 유료 경로를 열기 전

1. Google AI Studio에서 유료 `hotel-flow`와 무료 `hotel-flow-free`의 프로젝트 ID, 결제 연결 여부와 키 소속을 분리해 확인한다. 각각 필요한 API에만 키 사용을 제한하고 서버 비밀 저장소에 넣는다. 무료 프로젝트에 유료 키를 재사용하지 않는다.
2. 유료 프로젝트의 AI Studio 결제·사용량 설정에서 프로젝트 지출 한도(Project Spend Cap) 지원 여부, 통화, 기간과 최소 설정액을 확인한다. 지원하면 월 **USD 9.00**으로 저장한 후 해당 프로젝트를 다시 열어 적용값을 확인한다. 메뉴가 없거나 이 금액을 적용할 수 없으면 유료 경로를 열지 않는다. Cloud Billing 예산 알림은 강제 차단 기능이 없다.
3. 월 $10 크레딧의 실제 지급·만료일과 적용 대상 모델을 확인한다. 앱 한도를 $8.00으로 두고 단가표와 동시 비용 예약 검증 후에만 연다. 공급자 지연, 타 서비스 사용, 단가 변경에 따라 선불 8,000원이 차감될 수 있다. 실시간 잔액 조회나 완전한 지출 방지를 약속하지 않는다.
4. 긴급 중단은 인증된 `POST /api/ops-admin/ai/stop`으로 외부 송신을 막는다. 진행 중인 요청과 UNKNOWN을 대조한다. 월초에는 자동 리셋하지 않는다. `POST /api/ops-admin/ai/resume`은 긴급 중단만 해제한다. 두 요청에는 선택적으로 `reason`에 INCIDENT, MAINTENANCE, BUDGET_REVIEW 또는 VERIFIED를 지정한다.
5. `GET /api/ops-admin/ai/status`에서 실제 UTC 월, 적용 기간, 사용액·예약액·미결 건수·중단 상태를 확인한다. 실제 크레딧 지급과 미정산분을 대조한 뒤 `POST /api/ops-admin/ai/credits`로 `{"period":"YYYY-MM","creditsConfirmed":true,"reconciled":true}`를 보낸다. period에는 현재 UTC 월을 지정한다. 이전 주기보다 늦어야 하며 처리 중인 호출이 없어야 한다. 사용액과 예약액을 새 주기로 넘기지 않고 이전 기간 원장과 마감 수치를 보존한다. 긴급 중단 상태는 유지한다.
6. 모든 운영자 경로는 서버의 `X-Ops-Admin-Key`로 보호한다. 채팅, 명령 이력, 로그, 저장소, 브라우저에 키를 넣지 않는다. [비용 계산](AI_DESIGN.md)과 [보안 검수](SECURITY.md)를 함께 따른다.
