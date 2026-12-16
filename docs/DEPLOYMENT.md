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

## Step 4-A 무료 배포 구성

무료 티어 구성은 Render 웹 서비스, Neon PostgreSQL, Cloudflare Pages 조합을 기준으로 한다. 호스팅 가입과 공개 배포는 별도다. 공개하기 전에 각 계정의 무료 한도, 수면 정책, 전송량과 자동 과금 조건을 확인한다. 저장소의 `render.yaml`은 무료 인스턴스, 수동 배포, 유료 AI 한도 0 USD를 지정한다. Gemini 키를 비워 두면 운영 요약은 규칙 기반으로 실행된다.

### 백엔드

1. PostgreSQL에서 `btree_gist`와 Flyway V1~V10 실행 권한을 확인한다. 배포 DB에 TLS 호스트 검증이 적용된 JDBC URL을 사용한다. 기존 데이터가 있으면 마이그레이션 전에 백업한다.
2. Render Blueprint로 루트의 `render.yaml`을 읽는다. `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`에 관리형 DB 값을 주입한다. 계정 분리 시 Flyway 전용 접속 정보는 `SPRING_FLYWAY_URL`, `SPRING_FLYWAY_USER`, `SPRING_FLYWAY_PASSWORD`로 설정한다.
3. `FRONTEND_ORIGINS`에 실제 프런트 HTTPS 출처를 쉼표로 구분해 지정한다. 경로·마지막 슬래시·와일드카드를 제외한다. 예시는 `https://hotel.example.org`다. 생략 시 같은 출처로 제공한다. 관리자 API는 브라우저 교차 출처 허용 대상에서 제외한다.
4. 로컬 이미지 검증은 저장소 루트에서 다음 명령으로 한다. `/secure/hotel.env`는 저장소 밖에 두고 위 DB 환경변수와 도메인을 넣는다. Docker 컨테이너에서 DB에 도달할 수 있어야 한다.

```sh
docker build -t hotel-flow:4a backend
docker run --rm --memory=512m --env-file /secure/hotel.env -p 127.0.0.1:8090:8090 hotel-flow:4a
```

Maven 3.9.11과 JDK 21로 패키징하고 JRE 21 이미지에 JAR만 복사한다. BuildKit 환경에서 사설 프록시가 필요할 때는 `maven_settings`, `truststore` 빌드 시크릿과 프록시 DNS를 설정한다. 컨테이너는 UID 10001, prod, Serial GC, 최대 힙 75%로 실행된다. 포트 우선순위는 `PORT`, `SERVER_PORT`, 8090이다. 512MB에서 HikariCP 최소 유휴 1개·최대 4개(`DB_POOL_SIZE`), 요청 스레드 최대 32개다. 초기 예약은 `HOTEL_SEED_GROUPS=1`로 7건이다.

### 프런트엔드

`VITE_API_BASE_URL`은 빌드 시점의 공개 API 출처다. 예를 들어 `https://hotel-api.example.org`로 설정하면 일반 요청과 SSE 모두 그 출처의 `/api/`를 사용한다. 값을 생략하면 같은 출처에서 `/api/`를 프록시한다. 설정을 바꿀 때는 다시 빌드한다. 프런트 번들에는 서버 비밀값을 넣지 않는다.

| 호스트 | 빌드와 게시 설정 |
|---|---|
| Cloudflare Pages | 루트 `frontend`, Node 22.12 이상, `npm ci && npm run build`, 게시 `dist`. `public/_headers`를 복사한다. |
| Vercel | 루트 `frontend`, Vite, 설치 `npm ci`, 빌드 `npm run build`, 출력 `dist`. `vercel.json`을 적용한다. |
| AWS Amplify Hosting | 저장소 루트의 `amplify.yml`과 `customHttp.yml`로 빌드와 보안 헤더를 지정한다. 출력은 `frontend/dist`다. |

### 공개 전 점검

- prod에서 `GET /actuator/health`의 200과 UP을 확인한다. 서비스 DB 스키마 확인은 `/api/health`를 사용한다. Swagger와 Actuator 상세 응답을 닫는다. CSP에서 이미지 출처는 self와 data로 한정하고, 프런트의 연결 출처는 빌드 시 지정한 API만 추가한다.
- Tomcat native 전달 헤더 처리는 기본적으로 어떤 프록시도 신뢰하지 않는다. 프록시가 외부에서 들어온 전달 헤더를 덮어쓰는지 확인한 뒤 `TRUSTED_PROXY_REGEX`에 직접 연결하는 프록시 IP만 일치하는 정규식을 설정한다. 예시는 `^10[.]0[.]0[.]7$`이다. 미설정 시 프록시 뒤 사용자는 같은 IP 한도를 공유한다.
- 샌드박스 생성과 두 초기화 경로는 IP 해시별 첫 요청부터 1분간 합산 10회(`SANDBOX_STARTS_PER_MINUTE`, 개발 60회)다. 초과 시 429와 Retry-After를 보낸다. 14일 비활성 만료와 최대 100개 LRU는 별도로 적용한다.
- SSE는 프로세스당 100개, IP당 4개다. `X-Accel-Buffering: no` 응답과 10초 하트비트를 확인하고 중계 서버의 버퍼링을 끈다. 무료 인스턴스 재기동 후 시계·토큰 복원과 재구독을 확인한다.

## 유료 경로를 열기 전

1. Google AI Studio에서 유료 `hotel-flow`와 무료 `hotel-flow-free`의 프로젝트 ID, 결제 연결 여부와 키 소속을 분리해 확인한다. 각각 필요한 API에만 키 사용을 제한하고 서버 비밀 저장소에 넣는다. 무료 프로젝트에 유료 키를 재사용하지 않는다.
2. 유료 프로젝트의 AI Studio 결제·사용량 설정에서 프로젝트 지출 한도(Project Spend Cap) 지원 여부, 통화, 기간과 최소 설정액을 확인한다. 지원하면 월 **USD 9.00**으로 저장한 후 해당 프로젝트를 다시 열어 적용값을 확인한다. 메뉴가 없거나 이 금액을 적용할 수 없으면 유료 경로를 열지 않는다. Cloud Billing 예산 알림은 강제 차단 기능이 없다.
3. 월 $10 크레딧의 실제 지급·만료일과 적용 대상 모델을 확인한다. 앱 한도를 $8.00으로 두고 단가표와 동시 비용 예약 검증 후에만 연다. 공급자 지연, 타 서비스 사용, 단가 변경에 따라 선불 8,000원이 차감될 수 있다. 실시간 잔액 조회나 완전한 지출 방지를 약속하지 않는다.
4. 긴급 중단은 인증된 `POST /api/ops-admin/ai/stop`으로 외부 송신을 막는다. 진행 중인 요청과 UNKNOWN을 대조한다. 월초에는 자동 리셋하지 않는다. `POST /api/ops-admin/ai/resume`은 긴급 중단만 해제한다. 두 요청에는 선택적으로 `reason`에 INCIDENT, MAINTENANCE, BUDGET_REVIEW 또는 VERIFIED를 지정한다.
5. `GET /api/ops-admin/ai/status`에서 실제 UTC 월, 적용 기간, 사용액·예약액·미결 건수·중단 상태를 확인한다. 실제 크레딧 지급과 미정산분을 대조한 뒤 `POST /api/ops-admin/ai/credits`로 `{"period":"YYYY-MM","creditsConfirmed":true,"reconciled":true}`를 보낸다. period에는 현재 UTC 월을 지정한다. 이전 주기보다 늦어야 하며 처리 중인 호출이 없어야 한다. 사용액과 예약액을 새 주기로 넘기지 않고 이전 기간 원장과 마감 수치를 보존한다. 긴급 중단 상태는 유지한다.
6. 모든 운영자 경로는 서버의 `X-Ops-Admin-Key`로 보호한다. 채팅, 명령 이력, 로그, 저장소, 브라우저에 키를 넣지 않는다. [비용 계산](AI_DESIGN.md)과 [보안 검수](SECURITY.md)를 함께 따른다.
