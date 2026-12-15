# 검수 기록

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

## Phase별 필수 검수표

| 단계 | 필수 증거 | 현재 |
|---|---|---|
| 0 | 초기 기동과 DB 장애 복구 | 위 Phase 0 기록 |
| 1 | Step 1-A 정합성 10개 시나리오, Step 1-B REST·세션·운영 조회, 실제 DB와 Swagger | 49건 및 Swagger 흐름 통과 |
| 2-A | DES·자율 고객 및 직원·SSE·무중단 개입 | 전체 백엔드 65건 통과 |
| 2-B | 호텔명 편집, 운영 화면 5종, SSE와 시간 제어 | Chromium 검증과 두 빌드 통과 |
| 2-C | 고객 체험 탭, 보조 조회 및 충돌 복구 | 통과 |
| 후속 검수 | 통합 화면과 실시간 사용 흐름, 임의의 외부 입력 전체 기록 및 재생 | 미실행 |
| 4 | 실제 HTTP·DB·모델 기반 [보안 검수](SECURITY.md), 고객명·예약 메모 간접 인젝션 차단, 대화 스레드와 답변별 5개 영역, 서버 정책과 체험자 모드 9개 조합, 미허용 모델·잘못된 단가 차단, 429·키 누락·중단 시 폴백, $8 동시 예약, 월초 잠금과 수동 재개, 무료 경고·데이터 제한, 외부 한도 확인 | 미실행 |

## 동시 개입 검수

**F03, F05~F08, N02~N03, N06~N07** — Step 2-A에서 실제 자동 진행과 HTTP·SSE 개입을 검증했다. 위의 필수 시뮬레이션 검증에 실행한 범위를 기록했다. 아래는 화면과 외부 입력 전체 재생까지 포함하는 최종 검수 계획이다.

전용 PostgreSQL에서 같은 샌드박스의 실제 HTTP 세션과 DES 작업자를 동시에 실행한다. 시계를 재생 상태로 두고 SSE를 구독한다. 시드, 배속, 명령별 접수 가상 시각·순번·요청 키와 실행 전후 DB 상태를 기록한다. 다른 샌드박스도 구독해 이벤트가 섞이지 않는지 확인한다.

| 시나리오 | 자극 | 통과 조건 |
|---|---|---|
| 동일 검증 경로 | 같은 초기 상태에서 `USER`와 `VIRTUAL_GUEST`가 정원 경계·재고 부족·동일 날짜와 인원으로 각각 예약을 요청한다. | 두 호출이 같은 서비스와 검증 로직을 통과한다. 주체 외 조건이 같으면 견적·승인 여부·거절 사유가 같다. 사용자 전용 우회가 없다. |
| 마지막 객실 경합 | 같은 상품·기간의 잔여 1실에 사용자와 가상 고객의 요청을 동시에 보낸다. 접수 순서를 바꾸어 반복하고 성공 요청을 재전송한다. | 행 잠금과 배정 구간 제약을 확인한다. 확정·활성 배정·모의결제는 각 1건, 겹치는 배정은 0건이다. 다른 요청은 충돌로 기록되며 사용자 요청이 거절되면 HTTP 409다. 재전송은 추가 효과가 없다. |
| 연장과 신규 배정 | 다음 예약의 확보 구간과 겹치도록 기존 투숙객의 숙박 연장과 신규 예약을 경합시킨다. | 동일 객실 외에 대안이 없을 때 두 요청 중 하나만 성공한다. 거절된 연장은 기존 퇴실 시각·가격을 유지한다. 객실당 동시 점유는 최대 1건이며 실패한 명령의 청구는 0건이다. |
| 청소 병목과 실시간 추적 | 모든 청소 직원이 작업 중일 때 사용자가 퇴실하고 다음 가상 고객이 도착하도록 한다. 대체 가능한 객실은 없게 한다. | 새로고침 없이 SSE에 퇴실(`USER`), 대기 등록(`SYSTEM`), 도착(`VIRTUAL_GUEST`), 지연 판정(`SYSTEM`), 청소 시작·완료(`VIRTUAL_STAFF`)가 나타난다. 대기 중 입실과 직원 중복 배정은 0건이다. |
| 추적과 재연결 | 위 시나리오에서 SSE를 끊고 마지막 순번으로 재연결한다. 로그·이력·SSE를 대조한다. | 동일 사건의 실행 주체·순번·원인·결과가 일치한다. 주체 누락, 타 샌드박스 노출, 재생 후 누락·중복 표시가 없다. 예약 ID가 없는 거절도 요청별로 추적된다. |
| 운영 지속과 재현 | 경합 직후 자동 운영을 그대로 두고 미리 예약한 다음 고객·직원 사건까지 관찰한다. 같은 외부 입력을 기록된 순서로 재생한다. | 강제 정지·배속 변경·수동 재개 없이 가상 시각이 전진하고 두 후속 사건이 각각 한 번 처리된다. 재생 결과에서 업무 상태·주체·승패가 일치한다. |
| 최소 UI | 고객 체험 탭에서 조건 입력 후 예약과 Walk-in을 각각 시도하고 내부 처리 과정을 연다. | 주요 동작은 1~2클릭, 각 확정 버튼은 1클릭·업무 요청 1건이다. 별도 홍보 홈페이지·결제창·카드번호 입력 없이 결과와 운영 영향을 확인한다. |

## 실행마다 복사할 기록

- 날짜 / Phase / 요구사항 ID / 커밋과 작업본 차이 / 담당
- 환경·버전 / 마이그레이션 / 시드와 가상 기준 시각 / 실제 기준 시각
- 사전 조건 / 명령과 요청 / 기대 HTTP·화면·DB 상태 / 실제 결과
- 실행 건수 / 통과 / 실패 / 예상 실패 / 건너뜀 / 미실행과 이유
- 증거 경로(비밀 제거) / 재현 절차 / 결함 원인과 조치 / 재검증 / 다음 단계 진입 여부
