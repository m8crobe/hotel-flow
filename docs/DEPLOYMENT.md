# HotelFlow AX 배포 가이드

EC2 또는 다른 Linux VM 한 대에 배포할 때는 [첫 설치·백업·이전·복귀 절차](MIGRATION.md)를 사용한다. `deploy/compose.yaml`은 Caddy와 정적 화면, Spring API, PostgreSQL 17을 함께 실행한다. [운영 기록 양식](../deploy/record.example.md)을 비공개로 보관한다.

**공개 배포 전 운영 절차** · 로컬 컨테이너와 정적 빌드를 검증했다. 외부 계정의 무료 자격·비용·콘솔 설정은 배포 시 확인한다. [0원 구성](#step-4-a-무료-배포-구성) → [공개 전 점검](#공개-전-점검) → [선택적 Gemini 연결](#유료-경로를-열기-전) 순으로 진행한다.

## 개발 환경과 .env.example

[환경변수 예제](../.env.example)의 빈 키는 그대로 두어도 된다. 아래 표에 포함된 `hotel.*` 속성은 백엔드 `application.yml` 기준이며 배포용 추가 변수는 해당 플랫폼의 환경 설정에서 지정한다.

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
| GEMINI_PAID_API_KEY, GEMINI_PAID_MODEL | 비어 있음 | 유료 프로젝트 전용 키와 초기 선택 모델 ID |
| GEMINI_FREE_API_KEY, GEMINI_FREE_MODEL | 비어 있음 | 무료 프로젝트 전용 키와 초기 선택 모델 ID |
| AI_ROUTING_MODE | PAID_FIRST | FREE_FIRST, PAID_ONLY도 허용 |
| AI_PAID_SWITCH_THRESHOLD_USD | 8.00 | 서버 전체 전환 기준. 값이 유효하지 않으면 유료 차단 |
| AI_MONTHLY_CREDIT_USD | 10.00 | 기존 API 필드 remainingCreditUsd 계산용 월 크레딧 가정값. 실제 지급액을 확인해 조정한다. 유료 전환 한도는 별도다 |
| AI_KRW_PER_USD | 1500 | 원화 표시용 추정 환율, 실시간 환율이 아님 |
| AI_SESSION_LIMIT | 100 | 샌드박스별 UTC 일일 AI 질문 상한 |
| AI_IP_DAILY_LIMIT, AI_DAILY_LIMIT | 100, 1000 | UTC 일별 IP·전체 상한. 질문과 외부 호출 수에 각각 적용 |
| AI_MAX_OUTPUT_TOKENS | 1024 | 회차당 최대 출력, 1~8192 |
| OPS_ADMIN_KEY | 비어 있음 | 서버 전용 고강도 비밀. 미설정 시 관리자 접근 차단 |
| OPS_ADMIN_ENABLED | 개발 `true`, prod `false` | `hotel.ops-admin.enabled`. `prod`에서 기본 비활성(404)으로 Caddy 없는 배포의 관리자 노출 차단 |
| OPS_ADMIN_ALLOWED_IPS | 비어 있음 | `hotel.ops-admin.allowed-ips`. `OPS_ADMIN_ENABLED=true`일 때 허용할 숫자 IP/CIDR 목록(쉼표 구분, DNS 조회 없음) |
| TRUSTED_PROXY_REGEX | prod `(?!)` | Tomcat `internal-proxies`. 직접 연결하는 사설 리버스 프록시 IP만 일치하도록 지정(공인 IP 일치 패턴 기동 거부) |

키와 허용 목록의 모델별 단가가 유효해야 해당 경로가 열리며, 기본 모델 변수가 비어 있거나 목록에 없으면 경로의 첫 항목을 선택한다. 로컬 DB가 준비되지 않으면 `docker compose ps`, 포트 충돌, 기존 볼륨과 계정 일치 여부부터 확인한다. 자동으로 볼륨을 삭제하지 않는다. 클라우드의 JRE 전용 환경은 설치 스크립트가 JDK 21과 Maven 프록시·CA 설정을 별도로 준비한다.

## Step 4-A 무료 배포 구성

무료 티어 구성은 Render 웹 서비스, Neon PostgreSQL, Cloudflare Pages 조합을 기준으로 한다. 호스팅 가입과 공개 배포는 별도다. 공개하기 전에 각 계정의 무료 한도, 수면 정책, 전송량과 자동 과금 조건을 확인한다. 저장소의 `render.yaml`은 무료 인스턴스, 수동 배포, 유료 AI 한도 0 USD를 지정한다. Gemini 키를 비워 두면 운영 요약은 규칙 기반으로 실행된다.

### 비용을 열지 않는 조합

| 구성 | 정적 프런트 | 백엔드 | PostgreSQL |
|---|---|---|---|
| 저장소 설정 활용 | Cloudflare Pages | Render Free | Neon Free |
| 관리형 서비스 대안 | Vercel Hobby | Koyeb 무료 인스턴스 | Supabase Free |
| 직접 관리 | Cloudflare Pages 또는 Vercel | Oracle Cloud(OCI) Always Free 대상 VM | 같은 OCI VM에 PostgreSQL 17 직접 설치 또는 Neon |

- **0원 목표 조건**은 각 서비스의 무료 플랜 자격·사용량 범위 안에서, 유료 추가 기능과 자동 확장을 끄고 `AI_PAID_SWITCH_THRESHOLD_USD=0`, 유료 키 미등록으로 운영하는 것이다. 첫 배포에는 무료 키도 비워 둔다. 무료 인스턴스 제공 지역, 개인 프로젝트 이용 조건, 휴면·콜드 스타트, 빌드 시간, 저장 공간·백업·송신량 한도를 먼저 확인한다. 초과 과금 차단을 보장할 수 없으면 해당 리소스를 만들지 않는다.
- **Neon·Supabase**에서는 앱과 가까운 지역에 전용 DB를 만든다. PGJDBC URL은 `jdbc:postgresql://<호스트>:<포트>/<DB>?sslmode=verify-full` 형태다. 공급자의 CA를 신뢰하도록 설정하고 비밀번호는 분리한다. 연결 한도가 작으면 `DB_POOL_SIZE`를 줄인다. Flyway는 직접 연결 또는 세션 풀러에서 실행하고 앱 역할에 필요한 업무 스키마 권한만 부여한다.
- **Koyeb**에서는 Git 빌드 루트를 `backend`로 두고 Dockerfile, HTTP 포트 8090, 상태 확인 `/actuator/health`를 선택한다. 플랫폼이 `PORT`를 주입하면 서비스 포트도 일치시킨다. Render와 같은 서버 변수를 설정한다.
- **OCI**에서는 무료 표시가 있는 컴퓨트·부트 볼륨 한도를 확인한다. VM 아키텍처에 맞게 이미지를 빌드한다. PostgreSQL은 사설 네트워크에 두고 데이터 볼륨과 백업을 관리한다. 위 표의 OCI DB는 자체 설치 기준이다. 관리형 DB에는 별도 요금이 생길 수 있다. API는 루프백에 바인딩하고 TLS 프록시에서만 공개한다. DB 포트는 인터넷에 열지 않는다.

### 백엔드

1. PostgreSQL에서 `btree_gist`와 Flyway V1~V12 실행 권한을 확인한다. 배포 DB에 TLS 호스트 검증이 적용된 JDBC URL을 사용한다. 기존 데이터가 있으면 마이그레이션 전에 백업한다.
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

- prod에서 `GET /actuator/health`의 200과 UP을 확인한다. 서비스 DB 스키마 확인은 `/api/health`를 사용한다. Swagger와 Actuator 상세 응답을 닫고(`prod`에서는 Spring Security 허용 목록에서도 제외), Spring Boot가 직접 `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Permissions-Policy`, CSP를 반환한다. CSP에서 이미지 출처는 self와 data로 한정하고, 프런트의 연결 출처는 빌드 시 지정한 API만 추가한다.
- Caddy 없는 배포(`render.yaml` 등)에서도 `prod` 기본값은 `OPS_ADMIN_ENABLED=false`이므로 `/api/ops-admin/**`는 `OPS_ADMIN_KEY` 설정 여부와 무관하게 404로 닫힌다. 운영자 API를 원격에서 열어야 할 때만 `OPS_ADMIN_ENABLED=true`와 함께 `OPS_ADMIN_ALLOWED_IPS`(예: `203.0.113.10/32`) 및 고강도 `OPS_ADMIN_KEY`를 설정한다.
- Tomcat native 전달 헤더 처리는 기본적으로 어떤 프록시도 신뢰하지 않는다(`TRUSTED_PROXY_REGEX=(?!)`). 프록시가 외부에서 들어온 전달 헤더를 덮어쓰는지 확인한 뒤 `TRUSTED_PROXY_REGEX`에 직접 연결하는 사설 프록시 IP만 일치하는 정규식을 설정한다. 예시는 `^10[.]0[.]0[.]7$`이다. 기동 시 `TrustedProxyValidator`가 공인 인터넷 IP에 일치하는 과도한 패턴(`.*` 등)을 거부한다. 미설정 시 프록시 뒤 사용자는 같은 IP 한도를 공유한다.
- 샌드박스 생성과 두 초기화 경로는 IP 해시별 첫 요청부터 1분간 합산 10회(`SANDBOX_STARTS_PER_MINUTE`, 개발 60회)다. 초과 시 429와 Retry-After를 보낸다. 14일 비활성 만료와 최대 100개 LRU는 별도로 적용한다.
- SSE는 프로세스당 100개, IP당 4개다. `X-Accel-Buffering: no` 응답과 10초 하트비트를 확인하고 중계 서버의 버퍼링을 끈다. 무료 인스턴스 재기동 후 시계·토큰 복원과 재구독을 확인한다.

## 유료 경로를 열기 전

**선불 8,000원 보호가 최우선이면 유료 키를 등록하지 않고 한도 0을 유지한다.** 앱은 공급자의 실시간 잔액을 알 수 없다. 크레딧이 만료되거나 적용 대상이 다르면 앱 한도 아래에서도 선불 잔액이 차감될 수 있다. 여러 클라이언트의 사용분, 집계 지연, 세금과 환율도 고려한다.

### 1. 프로젝트와 키 분리

| 프로젝트 | 결제 확인 | 서버 비밀과 설정 |
|---|---|---|
| `hotel-flow-free` | 유료 결제 미연결, 무료 모델·쿼터와 데이터 이용 조건 확인 | `GEMINI_FREE_API_KEY`, 무료 모델 ID, 무료 조건일 때 입력·출력 단가 각각 0 |
| `hotel-flow` | 지급된 크레딧의 잔액·적용 모델·만료일, 자동 충전 여부와 선불 잔액 확인 | `GEMINI_PAID_API_KEY`, 유료 모델 ID, 운영 서버의 공식 가격표 접근 여부 확인 |

1. [Google AI Studio](https://aistudio.google.com/)에서 두 프로젝트를 만들거나 각각 가져온다. 표시 이름과 실제 프로젝트 ID를 대조하고 각 프로젝트에서 별도 API 키를 만든다. 유료 키는 아래 지출 통제 확인 후에만 서버에 주입한다.
2. [Google Cloud 콘솔 → API 및 서비스 → 사용자 인증 정보](https://console.cloud.google.com/apis/credentials)에서 해당 프로젝트와 키를 선택한다. **API 제한사항 → 키 제한 → Generative Language API**(`generativelanguage.googleapis.com`) **하나만** 선택해 저장한다. 필요하면 API 라이브러리에서 먼저 활성화한다. 두 키 모두 다시 열어 허용 목록을 확인한다. 서버에 고정 송신 IP가 있으면 애플리케이션 제한에 그 IP도 지정한다.
3. 비밀 저장소에 경로별로 분리해 넣고 서버를 재시작한다. 키는 Git, 프런트엔드, 로그, 화면 캡처에 남기지 않는다. 무료 전송 가능성을 알리는 안내 문구를 확인하고 가상 데이터만 쓴다. 키 노출 시 즉시 중단하고 해당 키를 폐기·교체한다.

### 2. Cloud Billing 예산 알림

1. [Cloud Billing](https://console.cloud.google.com/billing)에서 유료 프로젝트에 연결된 결제 계정을 선택하고 **예산 및 알림 → 예산 만들기**를 연다. 기간은 매월, 범위는 `hotel-flow` 프로젝트로 지정한다. 다른 서비스 사용분도 보려면 서비스 필터를 전체로 둔다.
2. 고정 예산을 실제 승인액과 결제 계정 통화에 맞춘다. 크레딧 적용 전 총사용액을 기준으로 경고받으려면 비용 절감액 필터에서 해당 크레딧의 차감을 제외한다. 실제 비용 기준 알림을 **50% / 80% / 90%**로 설정한다. 예산이 USD 10인 경우 각각 USD 5 / 8 / 9다.
3. 수신할 결제 관리자 또는 모니터링 알림 채널을 지정하고 저장한 뒤 범위·수신자·기준을 재확인한다. 50%에서 사용 추이를 확인하고 80%에서 앱의 유료 전환 여부를 대조한다. 90%에서는 긴급 중단 후 미결 비용을 확인한다. [예산 알림](https://cloud.google.com/billing/docs/how-to/budgets)은 결제를 차단하지 않으며 도착이 늦을 수 있다.

### 3. Google AI Studio Project Spend Cap

1. AI Studio의 유료 프로젝트 `hotel-flow`를 열고 사용량·결제(Usage & Billing)에서 **Project Spend Cap** 또는 프로젝트별 지출 한도 편집을 찾는다. 적용 프로젝트, 월 단위 기간, 통화와 적용 가능 최솟값을 확인한다.
2. 월 **$9.00 USD**로 저장한 후 다시 열어 적용값과 효력 시점을 확인한다. 계정에 해당 제어가 없거나 $9를 설정·검증할 수 없으면 유료 경로를 닫아 둔다. 공급자 화면과 제공 범위는 계정별로 다를 수 있다.
3. 월 $10 크레딧을 실제로 확인한 경우에 한해 앱의 `AI_MONTHLY_CREDIT_USD=10.00`, `AI_PAID_SWITCH_THRESHOLD_USD=8.00` 예시를 적용한다. 크레딧 확인값이 다르면 예산과 한도를 낮춰 다시 검토한다. 앱은 유료 요청 전 최대 예상 비용을 선점하고 잔여 예산이 부족하면 유료 후보를 제외한다. `PAID_FIRST`에서는 무료 송신이 가능하면 무료로, 불가하면 규칙 기반 요약으로 전환한다. [비용 정산 기준](AI_DESIGN.md#전역-비용-예약과-정산)을 참고한다.

## 단일 서버에서 Gemini 연결

처음에는 [격리된 라이브 테스트](TEST_REPORT.md#선택적-gemini-검증)로 유료와 무료 프로젝트를 하나씩 확인한다. 공개 서버에서 유료 경로를 열면 모든 방문자가 전역 예산을 공유한다. 앱 추정 한도는 공급자의 실제 결제 차단을 보장하지 않는다.

기존 서버에서는 API와 웹을 함께 다시 빌드한다. API 시작 시 Flyway가 V13까지 자동 적용한다. V12는 기존 유료 선택을 복사한다. 업데이트 전 무료 전용으로 저장된 세션은 직전 유료 선택을 복원할 수 없어 한 번 다시 선택해야 할 수 있다. 기존 세션과 원장을 보존한다. `deploy/.env`의 선택 변수 `AI_MAX_OUTPUT_TOKENS`는 Compose가 API에 전달한다. 미지정 시 1,024다. Hydrogen의 출력 선점액은 안전 여유 포함 1,024에서 $0.009216, 4,096에서 $0.036864이며 입력분은 별도다. Neon과 Hydrogen은 추론 수준 LOW를 사용한다. 실제 지출은 사용량으로 정산한다. 신규 설정은 `deploy/init.sh`가 생성한다. 기존 서버에서 초기화 스크립트를 재실행할 필요가 없다.

`deploy/.env`의 키·사이트 주소·DB 비밀번호·예산은 보존한다. 모델 변수는 초기 선택용이다. 이전의 `*_USD_PER_MILLION_TOKENS` 환경변수는 더 이상 사용하지 않는다. 유료 모델은 100만 토큰당 입력 $3.00 이하, 출력 $15.00 이하만 허용한다. 상한 적용에 추가 환경변수는 필요 없다. 운영 서버는 [모델 목록과 가격표](AI_DESIGN.md#모델-허용-목록과-단가)를 자동 조회한다. API 컨테이너에서 `generativelanguage.googleapis.com` 및 `aistudio.google.com/docs/pricing.md`로 HTTPS 연결이 가능해야 한다. 운영 반영 후 AI API 현황에서 선택 모델 단가와 Google 단가 확인 시각을 점검한다. 아직 단가를 받지 못했으면 무료 또는 규칙 경로만 사용한다. 표의 형식이 변경돼 판독이 불가한 경우 파서와 검증 사례를 함께 업데이트한다.

```sh
cd deploy
docker compose config --quiet
docker compose up -d --build api web
```

위 프로젝트별 한도와 단가를 확인한 후 기존 `deploy/.env`에 필요한 항목을 추가한다. 기존 DB 비밀번호와 사이트 주소를 보존한다. `deploy/compose.yaml`에 `HF_PAID_API_KEY` 매핑이 포함된 버전부터 지원한다.

| 설정 | 유료 프로젝트 | 무료 프로젝트 |
|---|---|---|
| 별도 키 | `HF_PAID_API_KEY` | `HF_FREE_API_KEY` |
| 초기 모델 ID | `HF_PAID_MODEL` | `HF_FREE_MODEL` |

- `HF_PAID_SWITCH_THRESHOLD_USD`는 이 서버 전체의 유료 전환 기준이다. 생략하거나 비워 두면 0으로 잠긴다. `HF_MONTHLY_CREDIT_USD`는 기존 API의 크레딧 추정용 값이며 기본값은 0이다. AWS 크레딧은 별도로 관리한다.
- `deploy/`에서 `docker compose config --quiet`로 검사한다. 백엔드 코드도 변경한 경우 `docker compose up -d --build --no-deps api`를 쓴다. 환경변수만 바꾼 경우 `docker compose up -d --no-deps api`로 적용한다. 유료 중단 시 전환 기준을 다시 0으로 지정해 적용한다.
- AI 운영 분석에서 자동(유료 우선)과 무료 API 체험을 각각 선택해 가상 데이터만 질문한다. 무료 전송 고지를 확인하고 응답별 실제 경로, 근거, 토큰과 추정 비용을 대조한다. 같은 키를 두 경로에 쓰면 무료 경로가 닫힌다.

## 운영자 중단과 수동 재개

`/api/ops-admin`과 `/api/ops-admin/**`는 브라우저에 노출하지 않으며 `prod` 프로필 기본값은 비활성(`OPS_ADMIN_ENABLED=false`, 404 반환)이다. 원격 운영 제어가 필요한 경우에만 `OPS_ADMIN_ENABLED=true`와 `OPS_ADMIN_ALLOWED_IPS`(관리 호스트의 고정 IP/CIDR)를 설정한 뒤 신뢰하는 관리 호스트에서 TLS로 호출한다. 서버의 `OPS_ADMIN_KEY`와 일치하는 `X-Ops-Admin-Key` 헤더가 필요하다. 키 미설정 시 접근할 수 없고 같은 IP에서 5회 연속 인증에 실패하면 15분간 차단된다.

| 순서 | HTTP 요청 | 판정 |
|---|---|---|
| 상태 확인 | `GET /api/ops-admin/ai/status` | `currentMonth`(실제 UTC), `period`(적용 주기), `stopped`, `paidLocked`, `spentUsd`, `reservedUsd`, `pending`, `unknown`과 `activeRoutes`를 확인한다. |
| 긴급 중단 | `POST /api/ops-admin/ai/stop` · `{"reason":"BUDGET_REVIEW"}` | `stopped=true`를 확인한다. 신규 외부 송신을 막고 진행 중인 호출과 사용량 미확인분을 공급자 내역과 대조한다. |
| 월 전환 | `POST /api/ops-admin/ai/credits` · `{"period":"YYYY-MM","creditsConfirmed":true,"reconciled":true}` | **매월 1일 자동 초기화하지 않는다.** 새 크레딧 지급과 미결 비용 대조를 마친 뒤 `YYYY-MM`을 `currentMonth` 값으로 바꾼다. 기존 주기보다 늦고 `pending=0`이어야 한다. 마감 원장을 보존하고 새 주기를 연다. 중단 상태는 유지한다. |
| 재개 | `POST /api/ops-admin/ai/resume` · `{"reason":"VERIFIED"}` | 중단만 해제한다. 같은 달 예산을 갱신하지 않는다. 상태를 다시 조회해 `stopped=false`와 실제 허용 경로를 확인한다. |

현재 주기의 단순 장애 복구에는 `credits`를 호출하지 않는다. 제어 요청의 `reason`은 선택 사항이며 INCIDENT, MAINTENANCE, BUDGET_REVIEW, VERIFIED를 지원한다. 아래 Bash 예시는 상태만 읽는다. 관리 호스트의 비밀 주입으로 `OPS_ADMIN_KEY`를 설정하고 실제 API 출처로 바꾼다. 셸 추적과 HTTP 디버그 로그는 끈다.

```bash
set +x
API_ORIGIN=https://hotel-api.example.org
printf 'X-Ops-Admin-Key: %s\n' "${OPS_ADMIN_KEY:?missing admin key}" |
  curl --fail --silent --show-error --header @- "$API_ORIGIN/api/ops-admin/ai/status"
```

POST 요청은 같은 헤더에 `Content-Type: application/json`과 표의 본문을 사용한다. [보안 기준](SECURITY.md)과 [관리자 검증 결과](TEST_REPORT.md#step-3-b-보안-검증)를 참고한다.

## EC2에서 요청한 버전만 배포하기

기존 Ubuntu EC2의 사용자 소유 `~/hotel-flow` 체크아웃과 `deploy/.env`, 실행 중인 PostgreSQL, 비대화형 sudo 및 cron을 전제로 한다. 서버에서 GitHub를 읽을 수 있어야 한다. 비공개 저장소는 서버에서 `ssh-keygen -t ed25519 -f ~/.ssh/hotelflow_read -N ''`로 전용 키를 새로 만들고 공개키(.pub)만 해당 저장소의 읽기 전용 Deploy key로 등록한다. 서버에서 GitHub 공식 SSH 호스트 지문을 대조한 뒤 연결한다. 기존 키는 보존한다. 전용 키가 없으면 origin을 사용한다.

1. 매번 GitHub 푸시와 EC2 배포 승인을 각각 확인한다. 두 작업 모두 승인되면 검증한 커밋을 main에 반영하고 같은 SHA로 production 브랜치를 fast-forward한다. GitHub만 승인되면 main까지만 반영한다. production 변경 권한은 배포 담당자로 제한한다. 이 브랜치로 서버에서 실행되는 코드와 컨테이너를 바꿀 수 있다.
2. EC2의 기존 main 체크아웃에서 `git fetch origin main production` 후 production이 main 이력에 있는지 확인하고 `git merge --ff-only origin/production`으로 갱신한다. 서버에서 GitHub 읽기 권한과 기존 DB 연결이 필요하다.
3. EC2에서 `cd ~/hotel-flow && bash deploy/install-release.sh`를 실행한다. 첫 배포에 성공하면 해당 사용자의 기존 crontab에 5분 간격으로 production을 확인하는 작업을 한 번 등록한다. 중지는 `crontab -e`에서 `hotelflow-release` 줄을 제거한다. 매 배포 시 production이 main 이력에 있는지, 기존 main 체크아웃이 깨끗하고 fast-forward 가능한지 확인한다.

서버가 순서대로 API와 웹을 빌드하고 `~/hotel-backups`에 DB 스냅샷을 만든 뒤 두 서비스를 교체한다. 백업 보관량과 디스크 여유를 점검한다. 서버에서 `journalctl -t hotelflow-release`로 확인한다. 외부에서는 `/release.txt`의 커밋 SHA와 `/api/health`의 UP을 함께 확인한다. 웹 버전 파일에는 공개 가능한 커밋 해시만 기록한다.

실패 시 동일 버전의 자동 재실행을 차단한다. 컨테이너 상태와 Flyway 결과, 백업을 확인하고 원인을 해결한 후에만 `~/.local/state/hotelflow/attempt`를 다른 이름으로 옮기고 재실행한다. DB는 자동으로 되돌리지 않는다.
