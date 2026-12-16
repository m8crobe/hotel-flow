# HotelFlow AX

HotelFlow AX는 가상 고객과 가상 직원이 자율 운영하는 호텔에 실제 사용자가 개입하면 어떤 일이 생기는지 관찰하는 이산사건 시뮬레이션(DES) 프로젝트다. `[고객 체험]` 모달에서 사용자는 1~2클릭으로 시뮬레이터가 예측할 수 없는 외부 이벤트를 발생시킨다. 독립적인 호텔 예약 서비스는 범위에서 제외한다. AI는 해당 체험자의 업무 데이터를 조회해 근거와 함께 설명한다.

**Step 4-A 운영 방식 실측 비교 및 배포 구성** · 호텔 업무 API와 자율 고객·직원, 가상 시간 제어, SSE, 고객 체험 모달과 운영 관찰 화면 8종을 제공한다. 새 세션은 1x로 재생한다. 실제 1초마다 0.5x는 10분, 1x는 20분, 2x는 40분, 3x는 1시간씩 진행한다. 읽기 전용 운영 분석과 비용·관리자 제어는 API로 제공한다. 하단 AI 입력 바와 전체 대화 화면, AI API 현황을 연결했다.

## 운영 워크스페이스 사용법

- 상단 호텔명을 눌러 편집한다. 첫 접속에는 팝업이 없다. 같은 브라우저에서 다시 열면 유효한 세션의 호텔명·가상 시각·예약·배속·재생 상태를 복원한다. `처음부터 초기화`는 확인 후 새 호텔과 토큰으로 교체한다.
- 시간 전진 버튼은 +6h, +12h, +24h다. 해당 시각까지 예약·입퇴실·청소 등 중간 사건도 순서대로 처리한다.
- **운영 통계**에서 일별·월별·분기별·연도별로 바꾸고 조회 기간을 선택한다. 차트마다 지표를 선택할 수 있다. 막대나 표의 행을 누르면 실제 집계 날짜와 8개 지표를 확인할 수 있다.
- **운영 현황**에서 점유율과 경보를 확인한다. **객실 현황**에서 층·등급·상태를 선택하면 맵과 목록에 같은 필터를 적용한다.
- **배정 캘린더**의 색상 막대에서 예약 상세를 열어 **프로세스 추적**으로 이동한다. 예약번호를 직접 입력하거나 최근 예약을 선택해도 된다. 단계별 실행 주체·변경 전후 값·결과는 행을 누르면 확인할 수 있다.
- **위기 상황 발생**에서 무단 퇴실 지연과 청소 병목을 선택하면 **이틀 뒤 15시까지** 모든 사건을 처리한다. 운영 현황에서 대기·진행 중인 청소와 지연 경보를 확인하고 객실 현황, 이벤트 로그, 프로세스 추적에서 원인을 살핀다. 시설 고장과 체크인·현장 방문 러시는 현재 시각에 발생한다. 결과 메시지에서 실제 대상 호실과 예약번호를 확인한다.
- 상단에 실시간 연결 상태를 표시한다. 연결 장애가 발생하면 마지막 업무 이벤트 ID로 재연결한다. 같은 출처에서 열린 탭은 샌드박스를 공유한다.

## AX 비교 사용법

1. **AI 분석 → AX 비교**에서 15시 입실 준비, 무단 퇴실 지연, 현장 방문·내일 수용, 예약 추적·정책 중 하나를 고른다. 지연 사례가 필요하면 측정 전에 위기 상황 발생 메뉴에서 청소 병목을 실행한다. 예약 추적은 현재 호텔의 예약번호를 선택하거나 입력한다.
2. **기존 방식 체험**을 누른 뒤 운영 메뉴와 자료를 확인한다. 첫 측정이 시계를 일시정지한다. 측정 완료를 누르면 실시간 경과와 메뉴 이동·클릭 수가 기록된다.
3. **AI 질의 방식 체험**으로 같은 자료를 조회하고 답변과 근거를 대조해 정확도를 직접 평가한다. 무료 API를 쓸 때는 하단 고지를 확인한다. 외부 키가 없을 때의 규칙 요약은 폴백으로 표시한다.
4. 조건이 바뀌면 **새 측정**으로 해당 시나리오를 다시 시작한다. 종료 후 **시계 재생**을 누른다. 메뉴를 이동해도 비교 결과가 유지된다. 새로고침하면 계측 기록이 사라지고 AI 질문과 답변은 대화 이력에 남는다.

[프로덕션 Docker 이미지와 무료 배포 설정](docs/DEPLOYMENT.md#step-4-a-무료-배포-구성)을 참고한다.

## 고객 체험과 보조 조회

예를 들어 사용자가 마지막 객실을 예약하는 순간 가상 고객도 같은 날짜에 같은 상품을 선택할 수 있다. 두 요청은 같은 도메인 서비스와 검증 로직을 거친다. 백엔드는 재생 중에도 두 명령을 같은 잠금으로 처리한다. 한 건만 확정되고 다른 요청의 충돌 사유가 기록되며 가상 직원의 작업은 계속된다.

운영 관찰 탭에서는 SSE로 상태 변경, 객실·직원 자원 경쟁, 예약 충돌과 청소 병목을 실시간으로 확인한다. 모든 이벤트 로그와 예약별 처리 이력에는 실제 사용자(`USER`), 가상 고객(`VIRTUAL_GUEST`), 가상 직원(`VIRTUAL_STAFF`), 시스템(`SYSTEM`) 중 누가 각 단계를 수행했는지 표시한다. [동시 개입 검수](docs/TEST_REPORT.md#동시-개입-검수)에서는 중복 배정 방지와 충돌 이후 운영 지속을 함께 확인한다.

왼쪽 **고객 체험**을 누르면 현재 운영 화면 위에 모달이 열린다. 재생 중이면 입력하는 동안만 멈추고 제출하거나 닫을 때 재생한다. 수동으로 멈춘 상태는 그대로 유지한다. 공통 상단 헤더, 예약 확인서, AI 응답에는 체험자가 설정한 호텔명(`sandbox.hotel_name`)을 표시한다. 별도 B2C 홍보 홈페이지, 호텔 소개 랜딩 페이지, 객실 이미지 갤러리, 다단계 결제 마법사는 제외한다.

1. **고객 체험**에서 입실일·퇴실일과 총 투숙 인원을 입력한다. 기본값은 가상 오늘부터 1박, 2명이다. 목록에서 객실을 고르면 정원·잔여 수량·할증과 엑스트라 베드를 포함한 숙박 총액이 보인다. 처음에는 정원과 잔여 수량을 만족하는 첫 상품을 선택한다. 정원 초과 상품은 선택할 수 없다. 한 객실의 최대 인원인 4명을 초과하면 객실을 나눠 예약한다.
2. `[예약]` 또는 오늘 입실 가능한 `[현장 방문]`(Walk-in)을 한 번 누른다. 당일에도 재고가 있으면 예약할 수 있다. 현장 방문에는 청소 완료 공실이 필요하다. 버튼이 비활성화되면 버튼 위 안내나 마우스 오버·Tab 키로 사유를 확인한다. 별도 결제창이나 카드번호 입력 팝업 없이 백엔드가 모의결제를 즉시 자동 처리한다.
3. 하단 **내 예약**에서 입실·얼리 체크인·숙박 연장·레이트 체크아웃·퇴실을 조작하거나 변경·취소 전에 위약금을 확인한다. `[프로세스 추적]`를 누르면 운영 관찰 탭에서 해당 예약의 이력이 열린다.

연계 이벤트를 선택하면 예약은 입실일 15시부터(얼리는 09시부터), 현장 방문은 즉시 입실을 시도한다. 연장은 1박, 레이트 체크아웃은 13시로 신청한다. 무단 지연을 선택하면 승인 퇴실 시각에서 한 시간 후 퇴실한다. 추가 요금은 해당 업무를 처리할 때 정산한다. 예약 & 투숙 조회, 결제 및 환불 내역, 운영 통계, 이벤트 로그를 같은 화면의 탭으로 연다. 위약금은 순매출에 중복 합산하지 않는다. [상세 조작과 인수 조건](docs/REQUIREMENTS.md#통합-워크스페이스)은 이후 단계의 구현 기준이다.

## 구성

- `frontend/` — React 19, TypeScript, Vite. 개발 서버가 같은 출처의 `/api` 요청을 백엔드로 전달한다.
- `backend/` — Java 21, Maven Wrapper, Spring Boot 3.5.x, Spring Security, MyBatis 3.0.x, Flyway. Springdoc OpenAPI와 Swagger UI를 제공한다. Spring AI 1.1.8 Google GenAI는 키와 모델·단가 설정이 없으면 로컬 요약으로 동작한다.
- `docker-compose.yml` — 로컬 PostgreSQL 17 한 개. 기준정보는 공유하고 업무 행은 `sandbox_id`로 격리한다. 가상 고객과 실제 사용자는 같은 업무 서비스를 거친다.

## 로컬 실행

Docker Engine과 Compose v2(`--wait` 지원), JDK 21, Node.js 24 및 npm, 첫 설치용 인터넷 연결이 필요하다. 아래는 Bash 기준이며 각 터미널은 저장소 루트에서 시작한다. Windows에서는 Maven 명령에 `mvnw.cmd`를 사용할 수 있다.

1. DB를 준비한다. 기존 `.env`가 있으면 유지한다. 새 파일에 필요한 항목은 [.env.example](.env.example)을 참고한다. DB 암호는 한 줄의 임의 16진수로 설정한다. AI·관리자 키는 필요 없다.

```bash
if [ ! -e .env ]; then
  (umask 077; set -C; printf 'POSTGRES_PASSWORD=%s\n' "$(openssl rand -hex 32)" > .env)
fi
docker compose up -d --wait
docker compose ps
```

2. 백엔드를 검증하고 실행한다. 기동 검사는 지정한 DB에 V1~V9를 적용하므로 전용 로컬 DB만 사용한다. 도메인 통합 테스트는 Testcontainers로 별도의 PostgreSQL을 띄운다. Docker 소켓과 최초 이미지 다운로드가 필요하다. PostgreSQL 계정은 `btree_gist` 확장을 생성할 수 있어야 한다.

```bash
cd backend
./mvnw clean verify
./mvnw spring-boot:run
```

   AI 보안 9종만 실행하려면 `backend/`에서 `./mvnw -Dtest=AiSecurityIntegrationTest test`를 사용한다. 기본 빌드는 외부 Gemini 호출을 제외한다. [검증 범위와 선택적 라이브 실행](docs/TEST_REPORT.md#step-3-b-보안-검증)을 참고한다.

3. 다른 터미널에서 프론트엔드를 실행한다.

```bash
cd frontend
npm ci
npm run build
npm run dev
```

4. 브라우저에서 `http://127.0.0.1:5173`의 ‘호텔 플로우 서울’과 ‘실시간 연결’ 표시를 확인한다. 아래 두 요청 모두 HTTP 200과 `{"status":"UP"}`을 반환해야 한다. DB가 끊기거나 `hotel` 스키마가 없으면 헬스 API는 503과 `{"status":"DOWN"}`을 반환한다.

```bash
curl -fsS http://127.0.0.1:8090/api/health
curl -fsS http://127.0.0.1:5173/api/health
docker compose exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT version, description, success FROM public.flyway_schema_history"'
```

두 개발 서버는 각 터미널에서 Ctrl+C로 종료하고 루트에서 `docker compose down`으로 DB를 내린다. 볼륨은 유지된다. 기존 볼륨의 계정은 `.env` 수정만으로 바뀌지 않는다. 포트 변경과 배포 주의사항은 [배포 가이드](docs/DEPLOYMENT.md)를 따른다.

## Swagger UI로 예약에서 청소까지

백엔드의 `/swagger-ui/index.html`에서 각 작업을 펼치고 **Try it out → Execute**를 누른다. OpenAPI JSON은 `/v3/api-docs`다. 기본 설정에서 서울 가상 시각은 2026-06-18 15:00이다.

1. `POST /api/sandboxes`에 `{"seed":42}`를 보낸다. 응답의 `token` 값만 **Authorize**에 붙여 넣는다. 서버가 토큰으로 샌드박스를 결정한다. 토큰을 공유하거나 로그에 남기지 않는다. 아래 예시 시각을 고정하려면 즉시 키 `pause-1`로 `POST /api/simulation/pause`를 호출한다. 재생 중에는 가상 직원이 조회 전에 청소를 시작할 수 있다.
2. `POST /api/reservations`에서 아래 예시와 `Idempotency-Key` 값 `book-1`을 사용한다. 호실을 생략하면 재고를 확보하고 입실할 때 호실을 확정한다. 가상 이름 `guestName`과 예약 메모 `specialRequest`는 선택 사항이다. 응답의 `reservationNo`를 복사한다.

```json
{"product":"STD-D","arrival":"2026-06-18","departure":"2026-06-19","guestCount":2,"policy":"STANDARD"}
```

3. `POST /api/reservations/{reservationNo}/check-in`으로 입실한다. 키는 `in-1`, early는 false다. 이어서 같은 예약의 `/check-out`을 키 `out-1`로 호출한다. 새 업무마다 고유한 키가 필요하고 동일 요청을 재전송할 때만 재사용한다.
4. `GET /api/operations/cleaning`에서 해당 예약의 WAITING 작업을 확인한다. `GET /api/reservations/{reservationNo}/trace`에서 예약·배정·결제·입실·퇴실·청소 대기를 순서대로 확인한다.
5. `POST /api/simulation/advance`에 키 `tick-1`과 `{"minutes":60}`을 보낸다. 해당 작업이 대기열에서 사라지고 이력에 가상 직원의 청소 시작과 완료가 남는다. 시간 전진은 해당 샌드박스의 다른 예약에도 적용된다.

기본 상품·수수료는 [업무 규칙](docs/BUSINESS_RULES.md), 초기 시드 규모·TTL 설정은 [실행 설정](docs/DEPLOYMENT.md)을 참고한다.

## 자율 운영과 청소 병목 체험

1. 새 샌드박스에 로그인 절차 없이 토큰을 설정한다. `GET /api/sandboxes/current`로 현재 서울 가상 시각과 재생 상태를 확인한다.
2. `POST /api/simulation/presets/cleaning-bottleneck`으로 연속 숙박을 생성한다. `rooms`는 대상 호실이며 `delayedCheckout`과 `nextArrival`은 두 고객이 교대하는 시각이다. 시뮬레이션 명령마다 새 `Idempotency-Key`가 필요하다. 초기화는 예외다.
3. `POST /api/simulation/advance`에 응답의 다음 도착 시각을 넣는다. 기본 시작일 예시는 `{"target":"2026-06-20T15:00:00"}`이다. `GET /api/operations/summary`와 `GET /api/operations/cleaning`에서 대기와 지연을 확인한다. 같은 경로에 `{"minutes":120}`으로 전진하면 이력에서 직원별 청소와 지연 해소를 추적할 수 있다.
4. `POST /api/simulation/play`로 재생하거나 `POST /api/simulation/speed`에 `{"speed":2}`을 보내 배속을 변경한다. 허용 배속은 0.5·1·2·3이다. 일시정지 중 배속을 변경해도 재생은 별도로 시작한다. 한 번에 7일, 사건 5,000건까지 전진할 수 있다.

실시간 이벤트는 인증 헤더를 지원하는 스트리밍 클라이언트로 `GET /api/sandboxes/current/events/stream`을 구독한다. `clock`은 최신 시계, `domain`은 커밋된 업무 기록이다. 재연결 방법은 [SSE 계약](docs/SIMULATION.md#sse-구독과-복구), 전체 제어 경로는 [API 목록](docs/ARCHITECTURE.md#http-계약-개요)을 참고한다.

## 세션 복원과 초기화

- 생성 응답의 `token`을 `X-Sandbox-Token` 헤더로 전송한다. 같은 토큰으로 `GET /api/sandboxes/current`를 호출하면 호텔명과 가상 시각을 복원한다. 마지막 인증 활동을 기준으로 실제 14일간 유지된다. 기본 상한 100개를 넘으면 가장 오래 사용하지 않은 체험부터 정리되어 더 일찍 종료될 수 있다.
- 토큰이 누락되면 403, 만료·삭제·무효 토큰은 401이다. 401이면 기존 토큰을 버리고 새 샌드박스를 발급받는다.
- `POST /api/sandboxes/current/reset`은 현재 샌드박스의 이력을 삭제하고 새 토큰과 초기 상태를 반환한다. 성공 후 Swagger의 Authorize에도 새 값을 입력한다.

## 운영 조회 예시

아래 요청에는 생성 시 받은 토큰을 `X-Sandbox-Token`으로 보낸다. 날짜는 기본 시드의 서울 가상 시각 기준이다.

| 확인할 내용 | GET 경로 |
|---|---|
| 오늘의 입퇴실, 청소, 미해결 경보 | `/api/operations/summary` |
| 가상 고객의 오늘 입실 예정 | `/api/operations/reservations?actorType=VIRTUAL_GUEST&view=ARRIVAL` |
| 3층 디럭스 객실 | `/api/operations/rooms?floor=3&grade=DLX` |
| 유효한 호실 배정 | `/api/operations/calendar?from=2026-06-18&to=2026-06-20` |
| 직원별 작업과 가용 시각 | `/api/operations/staff` |
| 월별 운영 통계 | `/api/operations/statistics?granularity=MONTHLY&from=2026-05-01&to=2026-06-18` |
| 일별 점유율·순매출·취소율 | `/api/operations/daily?from=2026-06-15&to=2026-06-18` |
| 가상 직원의 업무 이력 | `/api/operations/events?actorType=VIRTUAL_STAFF&after=0` |

## AI 화면 사용법

- 하단의 예시 질문을 누르거나 질문을 입력한다. 최근 답변에서 이전 대화를 펼치거나 전체 대화로 전환한다. 왼쪽 **AI 분석 챗봇**(`#chat`)에서 이어서 질문할 수 있다. 참조 근거를 선택하면 조회 시각과 서버가 계산한 값을 확인할 수 있다.
- **AI API 현황**(`#usage`)은 현재 후보 경로와 제한 사유, 앱 전체의 금액 추정치와 내 세션의 사용량을 구분해 보여준다. 답변마다 실제 적용 경로를 확인한다. 키가 없으면 무료·유료 전송 없이 규칙 요약으로 동작한다.
- 무료 프로젝트를 연결하려면 서버에 `GEMINI_FREE_API_KEY`를 비밀값으로 주입하고 `GEMINI_FREE_MODEL`은 해당 프로젝트에서 허용한 모델 ID로, `GEMINI_FREE_INPUT_USD_PER_MILLION_TOKENS`와 `GEMINI_FREE_OUTPUT_USD_PER_MILLION_TOKENS`는 각각 0으로 설정한다. 서버에서 `generativelanguage.googleapis.com`을 허용하고 재기동한다. 저장소에 키를 커밋하지 않는다. 무료 전송 안내를 확인한 후 가상 데이터만 사용한다.

## 운영 분석 API 사용법

1. Swagger UI에서 샌드박스 토큰으로 인증한 후 `GET /api/ai/status`에서 내 모드·허용 모델 별칭·현재 경로·제한 사유를 확인한다. 무료 API 모드는 가상 데이터 전용이다. 개인정보를 입력하지 않는다.
2. 외부 호출 없이 확인하려면 `PATCH /api/sandboxes/current/ai-preference`로 `{"mode":"FALLBACK_SIMULATION","model":"standard"}`를 보낸다. 모드와 별칭 중 하나만 바꿔도 된다.
3. `POST /api/ai/chat`으로 `{"question":"오늘 객실 점유율과 청소 대기는 어때?"}`를 보낸다. 재시도할 때는 같은 `Idempotency-Key`를 사용한다. 응답에 호텔명, 요약, 위험 요인, 추천 조치, 근거와 비용이 담긴다.
4. `GET /api/ai/chat/history`에서 질문과 답변을 시간순으로 확인한다. 체험 초기화 시 해당 대화가 지워지고 서버의 전역 비용은 유지된다.

유료·무료 호출을 열기 전에 [프로젝트와 지출 한도 설정](docs/DEPLOYMENT.md#유료-경로를-열기-전)과 [무료 전송 조건](docs/AI_DESIGN.md)을 확인한다. 운영자 키는 Swagger나 브라우저에 입력하지 않는다.

## 문서 찾기

| 작업 | 읽을 문서 |
|---|---|
| 작업 시작과 인수인계 | [공통 지침](AGENTS.md), [진행 상황](docs/HANDOFF.md) |
| 범위와 정책 확인 | [요구사항](docs/REQUIREMENTS.md), [업무 규칙](docs/BUSINESS_RULES.md) |
| 데이터와 실행 흐름 | [아키텍처](docs/ARCHITECTURE.md), [시뮬레이션](docs/SIMULATION.md) |
| 모델 호출과 보호 장치 | [AI 설계](docs/AI_DESIGN.md), [보안](docs/SECURITY.md) |
| 결정 근거와 검증 | [개발 기록](docs/DEVELOPMENT_LOG.md), [테스트 보고서](docs/TEST_REPORT.md) |
