# 아키텍처와 데이터 경계

HTTP 실행 경로는 React 또는 개발용 Swagger UI → Spring Security → 컨트롤러 → 명령 서비스 → MyBatis → PostgreSQL이다. V1은 `hotel` 스키마, V2는 상품·정책·업무 테이블과 기간 제약, V3은 정원·투숙·초기 결제·추적 무결성 검사를 추가한다. V4는 만료 시각과 LRU 인덱스, V5는 임시 배정 플래그를 추가한다. 이력은 `public.flyway_schema_history`에 기록된다. V6은 기존 보장·지연 및 미완료 청소를 DES 큐로 이관하고 시계 기준점과 초기 계획 여부를 저장한다. React는 고객 체험 모달과 운영 관찰 화면 8종을 제공한다. V7은 AI 분석과 전역 비용 원장, 관리자 인증 실패 기록, 예약 메모 제한을 추가한다. V8은 기존 세션의 가상 시각·재생 상태를 보존하고 배속을 새 기준 1x로 이관한다. STD-D 정원과 베드 요금은 새 견적부터 적용한다. V9는 AI 감사 로그에 도구 이름 배열과 요청별 순서 조회 인덱스를 추가한다. V10은 샌드박스 발급·초기화의 IP별 요청 제한과 유료·무료 경로별 연속 실패 카운터를 추가한다. V11은 `ai_request.local_only`와 일별·분당 집계 인덱스를 추가한다. 기존 요청은 일반 질문으로 보존한다. V12는 `ai_preference.paid_model`에 마지막 유료 모델을 저장한다. 기존 무료 전용 행의 유료 모델은 미지정 상태로 둔다.

## 통합 워크스페이스

워크스페이스는 샌드박스별로 마운트한다. 세션 교체 시 필터·열린 상세·업무 이력·SSE 커서를 폐기한다. 인증된 fetch 스트림에서 `clock`으로 공용 시계를 갱신하고 `domain`은 최근 60건까지 유지한다. 180ms 안의 업무 변경들을 묶어 활성 화면과 헤더 요약을 다시 읽는다. 재연결 간격은 1초부터 최대 15초이며 마지막 ID를 헤더로 보낸다. 서버 데이터는 시간이나 상태를 클라이언트에서 임의로 전진시키지 않고 표시한다.

React의 단일 진입점에서 상단에 운영 관찰 탭을 배치하고 왼쪽 고객 체험 메뉴는 현재 화면 위에 모달을 연다. 별도 B2C 홍보 홈페이지, 랜딩 페이지, 객실 갤러리, 다단계 결제 라우트는 만들지 않는다. 탭을 바꿔도 같은 세션과 가상 시계를 사용한다. 최초 접속 시 모달 없이 기본 호텔명 ‘호텔 플로우 서울’로 즉시 진입한다. 헤더의 호텔명을 한 번 클릭하면 인라인 편집이 시작된다. `PATCH /api/sandboxes/current`로 저장한 `sandbox.hotel_name`을 공통 헤더·예약 확인서·AI 응답에 반영한다.

- **고객 체험**은 실행 중인 시뮬레이션에 외부 이벤트를 1~2클릭으로 입력하는 최소 UI다. 날짜·총인원 검색 → 객실 콤보박스와 견적(기준·최대 인원, 잔여 수량, 할증·엑스트라 베드 포함 총액) → 내 예약 목록 순서로 배치한다. 예약별 입퇴실·연장·변경·취소는 목록에서 바로 시작한다. 위약금 미리보기는 읽기 전용이며 확정 시 서버가 다시 계산한다.
- **운영 관찰**은 청소 대기·진행 지표, 객실 상태, 경보와 이력을 표시한다. 청소 전용 메뉴 없이 직원·대기열 API와 AI 도구를 유지한다. `[프로세스 추적]`는 선택한 예약 ID로 관찰 탭의 이력 조회를 연다. 서버는 세션 범위를 검증한다. 검색 조건은 워크스페이스에 보존하고 세션 교체 시 지운다.

### 원클릭 모의결제

| 상품 행 버튼 | 브라우저가 보내는 유일한 업무 요청 | 서버가 같은 트랜잭션에서 처리할 내용 |
|---|---|---|
| `[예약]` | `POST /api/reservations` | 기간 가용성·가격 재검증, 배정 구간 확보, 예약 확정·스냅샷 저장, 모의결제 원장 기록 |
| `[현장 방문]` | `POST /api/walk-ins` | 즉시 입실 가능 여부·가격 재검증, 예약·배정, 모의결제 원장 기록, 투숙 생성·점유 전환 |

한 번의 클릭으로 서버가 모의결제를 즉시 자동 처리한다. 프론트엔드는 별도 결제 API를 호출하거나 결제창·카드번호 입력 팝업·추가 승인 화면을 열지 않는다. 요청에 카드 정보를 받지 않고 외부 PG를 호출하지 않는다. 일부 단계라도 실패하면 전체를 롤백한다. 재전송에는 같은 요청 키를 써서 중복 처리를 막는다. 성공 응답을 받은 뒤에만 내 예약 목록과 예약 확인서를 갱신한다.

## 모듈 경계

단일 Spring Boot 프로세스와 하나의 PostgreSQL로 시작한다. 모듈 간 호출은 서비스 인터페이스를 거친다. REST 명령 또는 샌드박스별 DES 처리 묶음을 한 트랜잭션으로 커밋한다.

| 모듈 | 책임 |
|---|---|
| sandbox | 세션 해석, 호텔명·시드·활성 임대·가상 시계, 정리 |
| catalog / inventory | 공유 상품·요금·정책, 샌드박스별 객실 4축과 기간 배정 |
| reservation / stay / payment | 견적·확정·변경·취소, 입퇴실·노쇼, 모의 원장과 멱등성 |
| housekeeping / simulation | 활성 시계, 시간 점프, 우선순위 큐, 고객 행동과 프런트·청소 배차. 상태 전이는 업무 서비스를 경유 |
| operations | 조회 전용 통계, 이벤트 이력·예약 추적, 샌드박스별 SSE 재전송 |
| ai / opsadmin | 제한된 조회 도구와 응답, 전역 비용 제어 및 별도 관리자 인증 |

### 사용자 개입과 공통 명령 처리

REST, 시드 생성기와 가상 고객은 동일한 `BookingService`를 호출한다. `CommandBus`의 외부 입력과 `SimulationEngine`의 자동 틱은 같은 샌드박스 행을 잠근다. 바쁜 행은 자동 틱이 `SKIP LOCKED`로 넘기고 다음 처리 때 미정산 구간을 이어 간다. `DomainAttempt`가 양쪽의 예약 소유권 및 거절 처리를 공유한다. 승인한 명령은 본문·주체·대상·유형의 SHA-256 지문과 결과를 보관한다. 실제 사용자와 가상 고객의 동일 명령은 검증, 잠금, 상태 전이와 실패 처리를 모두 공유한다. 업무 명령에는 사용자 우선권이나 강제 정지 로직이 없다. 모달은 UI에서만 열기 직전 재생 상태를 기억해 pause와 play를 요청한다. [사건 순서](SIMULATION.md#시간과-사건-처리)를 정하는 짧은 잠금과 객실별 행 잠금으로 공유 상태를 보호한다. 화면 입력, SSE 전송, AI 호출을 기다리며 잠금을 유지하지 않는다.

예를 들어 체크아웃은 투숙·객실 잠금 → 점유 해제 → 청소 작업 등록 → 후속 사건·업무 이벤트 저장까지 한 번에 처리한다. 다른 명령이 마지막 객실을 이미 확보했다면 새 명령은 재검증에서 거절한다. 도메인 거절은 저장점까지 되돌린 뒤 거절 결과와 사유를 기록한다. 미준비 객실에 도착한 경우에는 도착 사실과 대기 상태를 별도로 보존한다. DB 무결성 예외는 전체 롤백 후 409로 응답한다. 거절은 큐 진행을 막지 않는다.

`GuestEvents`는 명시적으로 선택한 고객 이벤트를 처리한다. 선택이 없으면 기존 요청 지문을 유지하고, 선택이 있으면 정렬한 옵션까지 멱등성 검사에 포함한다. 같은 요청에서 실행하는 입실·추가 업무는 예약과 함께 커밋한다. 미래 행동은 `user/{reservationNo}` 키로 큐에 저장한다. `HotelClock`은 이 사건에 한해 USER 소유권을 검증하고 `DomainAttempt`로 입실 및 각 후속 업무를 처리한다. 업무 거절은 해당 단계의 저장점으로 되돌린다. 연장·레이트 승인 시 예정된 지연 퇴실도 이동하고, 예약 조건 변경·취소·실제 퇴실은 기존 사용자 계획을 해제한다.

### 이벤트와 프로세스 추적

호실 미지정 사전 예약은 `ROOM_HELD`로 재고를 확보한다. 입실 검증을 통과하면 `ROOM_ASSIGNED`로 확정하고 임시 확보를 해제한다.

서버는 세션과 내부 실행 경로로 `actor_type`을 판정한다. 요청 본문으로 주체를 지정할 수 없다. `reservation.actor_type`은 예약 생성자를 보존한다. 모든 이벤트 로그·SSE·예약별 이력의 `actor_type`은 **해당 단계의 실행 주체**이며 필수다.

| 주체 | 예시 |
|---|---|
| `USER` | 실제 사용자가 요청한 예약 확정·연장·퇴실 또는 해당 명령의 거절 |
| `VIRTUAL_GUEST` | 가상 고객의 예약 시도·도착·실제 퇴실 |
| `VIRTUAL_STAFF` | 가상 직원의 대체 객실 검토·청소 시작 및 완료 |
| `SYSTEM` | 노쇼 확정, 지연 판정, 청소 대기 등록, 직원 배차 |

같은 명령에서 파생된 사건은 `correlation_id`로 묶는다. 로그의 변경 전후 값은 허용한 필드만 JSON으로 기록한다. 예약이 생기지 않은 충돌은 예약번호 없이 운영 이벤트에서 추적한다. 예약별 `process_trace`는 복합 외래키로 같은 샌드박스와 예약의 이벤트만 참조한다. API는 두 경로 모두 같은 로그를 읽는다. 샌드박스별 순번 `seq`로 커밋된 이력을 [SSE로 재전송](SIMULATION.md#sse-구독과-복구)한다. 클라이언트에는 `actorType`으로 직렬화한다.

## PostgreSQL ERD

공유 마스터 외의 업무 행은 `sandbox_id`와 로컬 식별자를 복합키로 사용한다. 예약번호는 샌드박스별 순번으로 생성한다. 같은 예약번호가 여러 샌드박스에 존재할 수 있다.

```mermaid
erDiagram
    reservation {
        text sandbox_id PK,FK
        text reservation_no PK
        text guest_name "가상 고객명"
        text special_request "선택 입력 예약 메모, NULL 허용"
        jsonb price_snapshot
        timestamp guarantee_until
    }
    room_grade ||--o{ product : classifies
    room_type ||--o{ product : defines
    product ||--o{ room : offers
    room ||--o{ room_runtime_state : scopes
    sandbox ||--o{ room_runtime_state : owns
    sandbox ||--o{ guest : owns
    guest ||--o{ reservation : makes
    cancellation_policy ||--o{ reservation : snapshots
    reservation ||--o{ room_assignment : secures
    room_runtime_state ||--o{ room_assignment : assigns
    reservation ||--o{ payment_transaction : settles
    reservation ||--o{ cleaning_task : creates
    sandbox ||--o{ virtual_staff : employs
    virtual_staff o|--o{ cleaning_task : handles
    sandbox ||--o{ simulation_event : owns
    reservation o|--o{ simulation_event : schedules
    sandbox ||--o{ domain_event_log : records
    reservation ||--o{ process_trace : traces
    domain_event_log ||--o| process_trace : links
    sandbox ||--o{ command_receipt : remembers
```

- 공유 `pricing_rule`은 요금 버전과 가산액을, `hotel_policy_doc`은 정책 문서를 제공한다. 각 예약의 `price_snapshot` 배열에 변경 전후 박별 단가·할증·배율·베드 요금을 보존한다. 취소 정책은 코드·마감 시각·위약률·환불 가능 여부로 복사한다.
- `reservation`의 입퇴실 시각과 상태가 투숙 이력이다. `room_assignment`는 변경 전 배정을 비활성화해 이력을 보존한다. `payment_transaction`은 양수 금액과 PAYMENT·ADDITIONAL·REFUND를 사용한다. 순수납액은 결제 합계에서 환불 합계를 뺀다.
- `simulation_event`는 `(sandbox_id, due_at, priority, seq)` 순서로 처리한다. `(sandbox_id, event_key)`가 유일하며 예약번호 없는 수요 사건도 포함한다. `HotelClock`이 한 건씩 소비하면서 후속 사건을 다시 조회한다. `cleaning_task`는 작업 상태를 보관하고 직원·객실별 부분 유일 인덱스로 중복 작업을 차단한다.

선택 입력 `guestName`은 40자 이내의 가명으로 `guest`와 `reservation.guest_name`에 함께 저장한다. 생략한 경우 생성 시 자동 부여하며 변경 시에는 기존 이름을 유지한다. 실제 이름 입력을 요구하지 않는다. `reservation.special_request`는 최대 200자 선택 입력 예약 메모로, 생략하거나 공백만 입력하면 NULL을 저장한다. 두 필드는 업무 명령으로 해석하지 않는다. AI 조회용 뷰와 `getReservationProcessTrace` 응답에서 두 원문을 제외한다. 저장된 텍스트가 모델에 유입되지 않는지 [예약 데이터 검증](SECURITY.md#예약-데이터의-간접-프롬프트-인젝션-검증)에서 확인한다.

### AI 분석과 전역 원장

- 샌드박스별 `Layout`이 `useAi`의 선호, 질문 초안, 처리 상태와 이력을 유지한다. 운영 탭에서는 고정 입력 바를 사용하고 `#chat`에서 같은 입력 컴포넌트를 한 번만 렌더링한다. `#usage`는 현황과 전환 기록을 표시한다. 최초 진입, 질문 처리 후, 포커스 복귀, 화면 새로고침 및 보이는 페이지의 30초 주기에 동기화한다. DES 이벤트마다 AI를 요청하지 않는다.
- `AiConversation`은 현재 화면과 질문, 직전 답변의 예약 참조와 통계 기간을 해석한다. `screen`의 허용된 메뉴, 기간과 번호만 읽고 가격·정산·상태는 서버가 조회한다. 단순 일정과 기간 매출은 가상 기준 시각과 같은 읽기 트랜잭션에서 계산한다. `searchReservations`는 상품과 예약을 결제 원장에 연결해 입실 전 예약도 조회한다.
- `AiScope`는 공통 요약 조회 전에 범위·변경·외부 작업을 검사한다. 거절은 근거가 비어 있는 짧은 응답으로 남긴다. 서버가 직접 답할 항목은 일일 질문 한도에서 제외하고 발송 단계에서도 배제한다. 실제 DB 조회는 같은 샌드박스와 읽기 서비스를 사용한다. 유료 모델에는 최근 6턴에서 서버가 추출한 주제·근거 정보를 추가한다. 무료 모델은 검사한 현재 질문과 필요한 도구 자료를 받는다. 이전 대화 원문과 예약번호는 무료 모델에 보내지 않는다. 두 경로는 직전에 조회한 자료의 종류와 근거에서 확인된 상품·호실을 후속 질문의 단서로 쓴다. 지정된 가상 예약의 처리 단계는 서버가 직접 조회해 허용된 열만 첨부한다. 고객명·예약 메모 필드를 묻는 질문에는 서버가 그 호텔의 데이터로만 직접 답한다.
- 기본 관찰 범위는 인증된 가상 호텔 전체다. `getOperationsSummary`는 예약 생성 주체별 집계와 현재 직원을 포함한다. `getHotelOperations`는 서버가 허용한 6가지 업무 조회만 제공한다. 예약·거래·사건 원본의 자유 입력값과 식별자는 전달하지 않는다. 호실 미확정 예약의 임시 호실은 숨긴다.
- `AiRoomQuestion`과 `AiRoomService`는 단순 요금과 상태 질문을 현재 세션의 읽기 전용 스냅샷에서 처리한다. `RoomAvailability.firstArrival`이 배정과 청소가 끝나는 시각을 따라 다음 후보일을 찾고 `Pricing`으로 다시 검증한다. 복합 조건은 모델도 같은 업무 자료를 읽을 수 있도록 `getRoomStatus`, `findFirstAvailableStay`를 제공한다.

- 인증된 Principal에서 `SandboxContext`를 만든다. `AiReadService`는 도구별로 짧은 읽기 전용 REPEATABLE READ 트랜잭션에서 업무 집계를 얻는다. `hotel.ai_trace`는 예약 추적의 허용 열만 투영한다. 가상 시계는 외부 모델 응답 중에도 계속 진행하므로 각 근거에 조회 가상 시각을 붙인다.
- 샌드박스마다 현재 모드·모델과 마지막 유료 모델을 담은 `ai_preference` 한 행과 `ai_chat_message`의 질문·구조화 답변 쌍을 보관한다. 삭제 시 둘 다 CASCADE 처리한다. `ai_request`의 세션과 요청 키 해시는 한 쌍만 허용한다. 샌드박스 삭제 시 세션 참조가 NULL이 되고 일일 카운터와 전역 정산 근거는 유지된다.
- 전역 `ai_budget_state`를 잠근 짧은 트랜잭션으로 요청 접수와 매 회차의 비용 예약·정산을 처리한다. `ai_usage_log`는 요청별 복수 호출, `ai_switch_history`는 경로 결정과 주기 전환, `ai_security_audit_log`는 사유 코드와 서버가 허용한 도구 이름만 담은 `tool_names`, `ops_admin_attempt`는 직접 접속 IP 해시별 관리자 인증 실패를 보존한다. 외부 HTTP 호출은 잠금 밖에서 실행한다.
- [AI 설계](AI_DESIGN.md)의 수동 월 전환, 무료 경로 안내, 호출 상한을 적용한다. 새 예약과 메모 변경에는 앱 검증과 V7 트리거를 적용한다. 이전 200자 초과 메모를 소급 절단하지 않는다.

## 격리와 동시성

1. `POST /api/sandboxes`로 샌드박스 UUID·시드와 256비트 난수 토큰을 발급한다. 서버는 토큰의 SHA-256 해시만 저장하고 `X-Sandbox-Token` 헤더에서 샌드박스를 결정한다. 생성과 시드 데이터는 단일 트랜잭션이다.
2. 공유 마스터, 세션 해시 해석과 만료 정리를 제외하고 업무 SQL의 검색·변경·조인에 샌드박스 범위를 명시한다. REST에서는 USER만 본인 예약을 변경할 수 있다. 내부 시드와 시뮬레이터가 가상 주체를 지정한다.
3. PostgreSQL의 `btree_gist`가 필수다. 활성 배정에 `EXCLUDE USING gist (sandbox_id WITH =, room_no WITH =, tsrange(starts_at,ends_at,'[)') WITH &&)`를 적용한다. 종료와 다음 시작이 맞닿는 경우는 허용한다. CHECKED_IN 상태에 샌드박스·호실 부분 유일 인덱스를 둔다.
4. 샌드박스 행 잠금 후 호실 번호순으로 잠근다. 예약당 활성 배정과 최초 결제는 각각 최대 한 건이다. `Idempotency-Key`는 샌드박스 안에서 고유하다. 동일한 성공 요청은 원 응답을 재사용하고 다른 내용으로 같은 키를 사용하면 409다.
5. 인증 시 토큰 해시와 실제 DB 시각 기준 만료를 확인한다. `FOR UPDATE SKIP LOCKED`로 행을 얻으면 `last_active_at`과 그로부터 14일(336시간) 뒤의 만료 시각을 함께 갱신한다. 시간 이동 등으로 잠긴 경우 마지막 커밋에서 해시와 만료를 다시 검증하고, 활동 시각은 잠금 해제 후 다음 요청이나 SSE 하트비트에서 갱신한다. 예약·시계 변경은 기존 배타 잠금과 재검증을 거친다. 인증 DB 조회 실패는 503 `SANDBOX_UNAVAILABLE`로 응답한다. 브라우저는 기존 토큰 복원 중 401 `SANDBOX_INVALID_OR_EXPIRED`를 받았을 때만 새 세션을 발급한다.
6. 생성·초기화·주기 정리는 DB 트랜잭션 자문 잠금으로 직렬화한다. 만료 행을 먼저 지우고 필요할 때만 세션 행을 잠근 뒤 마지막 활동이 오래된 순으로 연관 행까지 삭제한다. 동률은 sandbox_id 오름차순이다. 발급 직전 한 자리를 비워 기본 상한 100개를 지킨다. 10분 주기 정리는 상한을 낮춘 경우에도 적용된다. 상한에 도달하면 14일 전에도 정리될 수 있다.
7. `/sandboxes/current/reset`은 인증된 기존 세션 삭제와 새 UUID·토큰·기본 호텔명·시드 생성을 한 트랜잭션에 묶는다. `/simulation/reset`은 호텔명을 보존하고 기본적으로 동일 시드를 사용한다. 실패하면 기존 세션과 데이터를 복원한다. 토큰은 발급·초기화 응답의 `token` 필드로만 반환한다.

## HTTP 계약 개요

아래는 `/api` 기준이다. 가상 시각은 서울 현지 시각, 요금은 KRW 정수다. 잘못된 입력 400, 인증 누락 403, 만료·무효 401, 범위 내 대상 없음 404, 재고·상태 충돌 409를 반환한다. 모델·요청 예시는 `/v3/api-docs`에서 확인한다.

| 방식과 경로 | 기능 |
|---|---|
| GET /health, POST /sandboxes | 공개 헬스체크와 체험 시작 |
| GET·PATCH /sandboxes/current | 현재 샌드박스 조회와 호텔명 수정 |
| POST /sandboxes/current/reset | 현재 체험 초기화 및 새 토큰 발급 |
| GET /rooms/products | 인증된 세션에서 정원 초과 상품까지 포함한 공용 마스터 7종 조회 |
| GET /rooms/availability (기존 /availability 호환) | arrival, departure, guestCount로 기간 조회. 물리 공실·현재 입실 가능·기간 가용·확보·판매 중지를 구분하고 미배정 예약에 따른 예약·현장 방문 제한을 heldBack·walkInHeldBack으로 구분 |
| POST /reservations, POST /walk-ins | 예약 또는 즉시 입실과 모의결제. 선택 쿼리 예시 `?events=EARLY,EXTEND,LATE,OVERDUE` |
| GET /reservations, GET·PATCH /reservations/{reservationNo} | 내 예약 목록, 상세 조회, 전체 조건 변경 |
| POST /reservations/{reservationNo}/preview | 본문 생략 시 취소, 조건 입력 시 변경 정산 미리보기 |
| POST /reservations/{reservationNo}/{cancel,check-in,check-out,late-checkout,extend,move,recover} | 취소, 입실(early=true 가능), 퇴실, 레이트, 연장, 이동, 노쇼 복구 |
| GET /reservations/{reservationNo}/trace | 프로세스 추적 |
| GET /operations/summary | 같은 시점의 가상 시각, 지표, 오늘의 입퇴실, 청소 작업량, 누적 노쇼·현재 지연·판매 중지와 미해결 경보 |
| GET /operations/room-board | 현재부터 1박의 호실 확정 배정·즉시 입실 여부와 상품별 공실·미배정 확보·즉시 판매 수량을 동일 스냅샷으로 조회 |
| GET /operations/rooms | 4축 상태와 확보 여부. floor와 grade로 필터링 |
| GET /operations/schedule | from·to 필수. 활성 배정과 투숙·준비 지연·무단 지연을 결합한다. 예정 구간이 지난 미퇴실도 조회한다 |
| GET /operations/reservations/{reservationNo} | 운영용 예약 상세. 목록과 상세 모두 walkIn 및 arrivedAt을 포함하고 선택 메모와 이름은 제외 |
| GET /operations/cleaning/completed | 완료 시각 역순으로 최근 100건 |
| GET /operations/calendar | 임시 확보를 포함한 활성 배정. from과 to를 함께 지정하면 해당 날짜 구간과 겹치는 배정만 반환 |
| GET /operations/reservations | 예약·투숙 목록. actorType(USER·VIRTUAL_GUEST), status, view, date, limit(기본 100, 최대 200), offset |
| GET /operations/cleaning, GET /operations/staff | 청소 대기·진행, 가상 직원의 상태·담당 호실·작업·예상 가용 시각 |
| GET /operations/penalties | 성공 이벤트에서 변경·취소·노쇼 위약금을 추출한다. 납입·환불과 별도 정산 항목이다 |
| GET /operations/ledger, GET /operations/metrics | 결제·환불 원장과 현재 점유율·누적 객실 매출·취소율 |
| GET /operations/forecast | 오늘부터 7일간 숙박일별 미마감 객실 수와 예약액 |
| GET /operations/statistics, GET /operations/daily | `granularity`는 DAILY(기본), MONTHLY, QUARTERLY, YEARLY. 미지원 값은 400 INVALID_INPUT. from과 to 생략 시 가상 오늘 |
| GET /operations/events | after 순번 이후 최대 200건. actorType으로 네 실행 주체 중 하나를 선택 |
| POST /operations/rooms/{roomNo}/facility | broken=true로 고장 주입, false로 복구 |
| POST /simulation/play, /simulation/pause | 자동 진행 재개 또는 일시정지 |
| POST /simulation/speed | `{"speed":1}`. 허용값 0.5, 1, 2, 3. 1x는 실제 1초에 가상 20분 |
| POST /simulation/advance | `minutes` 1~10,080 또는 미래 서울 시각 `target` 하나만 지정. 한 번에 최대 7일·5,000건 |
| POST /simulation/next-event, /simulation/next-day | 다음 사건과 해당 시각의 후속 사건, 다음 날 `time`(기본 09:00)까지 처리 |
| POST /simulation/presets/{scenario} | CLEANING, FACILITY, RUSH 중 하나. 처리 직후 `sandbox`와 `affected` 목록(호실, 예약번호, 업무)을 반환한다. CLEANING은 이틀 뒤 15시까지 사건을 처리한다 |
| POST /simulation/presets/cleaning-bottleneck | 이틀 연속 예약을 생성해 지연 퇴실과 청소 대기를 유발 |
| POST /simulation/reset | 새 토큰 발급. 호텔명은 유지하고 `sameSeed=false`로 새 시드 선택 |
| GET /sandboxes/current/events/stream | `text/event-stream`. 인증 필요. 화면 최초 구독은 `recent=true`로 최근 60건부터, 기본은 전체 이력. 재접속은 `Last-Event-ID` 또는 `after`, 연결 초과 시 429 |
| PATCH /sandboxes/current/ai-preference | 체험별 mode 및 허용 모델 ID 선택 |
| GET /ai/status | 현재 후보 경로·제한 사유와 본인 사용량, 무료 전송 고지 |
| POST /ai/chat | question과 선택 comparison으로 읽기 전용 분석 요청 |
| GET /ai/chat/history | 본인 질문과 답변 쌍을 시간순으로 조회 |

운영자 전용 경로는 공개 OpenAPI에서 제외한다. [운영자 절차](DEPLOYMENT.md#유료-경로를-열기-전)를 따른다.

오류 응답에는 안정적인 `code`와 사용자에게 보여 줄 한국어 `message`를 함께 담는다. 예를 들어 `ROOM_NOT_READY`이면 도착 기록을 보존하고 입실을 대기한다. `SANDBOX_INVALID_OR_EXPIRED`이면 새 세션을 발급받는다. 서버는 만료된 토큰으로 들어온 업무 요청을 새 체험에 자동 재실행하지 않는다.

### 초기 가상 통계와 조회 범위

Flyway V13은 `hotel.sandbox.initialized_on`과 `hotel.simulation_daily_history(sandbox_id, day)`를 추가한다. 이전 세션에는 이관 시의 가상 날짜를 저장하고 조회 시 더 오래된 거래·이벤트를 함께 확인한다. 새 세션에서는 대량 INSERT 한 번으로 마감된 가상 통계를 넣고 샌드박스 삭제 시 함께 정리한다. 같은 날짜에 초기 집계와 상세 원장이 중복 생성되지 않도록 [시드 경계](SIMULATION.md#초기-과거-통계)를 나눈다.

운영 통계의 `historicalDays`는 각 구간에 포함된 초기 집계 일수다. 차트와 AI 분석은 일별 합계를 활용하고 월별 값은 해당 기간에 맞춰 계산한다. 누적·월 매출은 초기 가상 객실 매출과 시뮬레이션의 마감된 숙박료를 합한다. 예약 목록·주체별 예약 통계·결제 원장·이벤트와 개별 예약 추적은 상세 기록만 조회한다. AI 통계에서 `coverage.from`은 최초 통계일, `detailFrom`은 상세 기록 시작일이다. 보유 기간 밖이면 금액 필드를 생략한다.

V14의 `room_night`는 최신 가격 스냅샷에서 박별 금액과 상태를 계산한다. `stay_income`은 마감한 박, 퇴실 시 남은 미사용 박 정산, 성공한 수수료 사건과 초기 일별 집계를 결합한다. 운영 지표와 AI 통계는 이 뷰를 샌드박스별로 읽는다. [숙박일 매출과 거래일 수납](BUSINESS_RULES.md#숙박일-매출과-거래일-수납)의 기준을 적용한다.

### 운영 조회 기준

- 요약은 읽기 전용 REPEATABLE READ 트랜잭션으로 조회한다. `workload`에서 오늘 입퇴실 예정은 각각 미입실 확정 예약과 퇴실 예정 재실 건수다. 실제 입퇴실 건수는 별도다. 평균 청소 대기 시간은 작업을 시작한 건의 등록부터 시작까지 걸린 분이다.
- `alerts`는 시설 고장, 대체 호실 검토, 무단 지연, 다음 입실 준비 지연, 청소 시작 지연을 현재 데이터로 판정한다. 해소된 경보는 목록에서 사라지고 원래 사건은 이력에 남는다.
- 운영 예약 목록은 이름·메모를 제외한다. `view`는 ALL, ARRIVAL, DEPARTURE, IN_HOUSE, NO_SHOW, OVERDUE 중 하나다. `date`는 입퇴실 예정 조회에서만 받으며 기본값은 가상 오늘이다. OVERDUE는 실제 퇴실 전까지만 표시한다.
- 날짜 구간은 서울 기준 양 끝 날짜를 포함하며 최대 366일이다. 실적 조회는 미래를 허용하지 않는다. 과거 점유율은 다음 날 00시 직전의 재실 수를 전체 객실 수로 나눈다. 오늘은 현재 가상 시각을 사용한다. 순수납액은 거래 발생일에 결제·추가 결제를 더하고 환불을 뺀다. 취소율은 해당 날짜 생성 예약 중 현재 CANCELLED인 비율이다. 다음 날 취소하면 전날 취소율이 바뀌고 환불은 다음 날 수납에 반영된다.
- `DashboardMapper.statistics`는 객실 점유, 거래, 예약 및 노쇼를 샌드박스별 일 단위로 집계한 뒤 기간별로 묶는다. 사건이 없는 날도 포함한다. `period` 라벨은 YYYY-MM-DD, YYYY-MM, YYYY-Q1~Q4, YYYY 중 하나이며 `date`와 `endDate`는 조회 범위에 포함된 실제 시작일·종료일이다.
- `occupied`와 `occupancyRate`는 일평균 점유 객실 수와 일평균 점유율이다. `payments`는 결제 및 추가 결제 합계, `refunds`는 환불 합계, `netReceipts`는 두 값의 차다. `revenue`는 숙박일 기준 객실 매출, `feeRevenue`는 위약금·부가요금이다. 판매 박수와 단가는 `soldNights`, `adrKrw`, `revParKrw`다. `reservations`에 현장 방문도 포함한다. `cancellationRate`는 기간 전체의 `cancelled / reservations`이며 분모가 0이면 0이다. 두 비율은 0~1로 전송한다. `noShows`는 해당 기간에 성공한 NO_SHOW 확정 사건 수다. AI 통계도 1회에 최대 366일을 조회한다. 개별 예약 조회에는 이 기간 제한을 적용하지 않는다.

업무 상태를 바꾸는 예약·입퇴실·시설·시계 명령에는 `Idempotency-Key`가 필요하다. 점유율은 점유 객실 수 / 전체 물리 객실 수, 취소율은 CANCELLED 건수 / 전체 예약 건수다. 분모가 0이면 0이다. 세션을 교체하는 초기화에는 요청 키를 요구하지 않는다. AI와 관리자 API는 [AI 설계](AI_DESIGN.md)를 따른다.

## Step 4-A 비교 조건과 재현성

`GET /api/operations/comparison?scenario=A`는 현재 샌드박스가 PAUSED일 때만 읽는다. A~D 중 D는 `reservationNo`가 필요하다. 서버는 REPEATABLE READ에서 시드, 가상 시각, 운영 근거, 고정 질문과 버전을 만든다. 시드는 JavaScript 정밀도 손실을 피하기 위해 문자열로 보낸다. 버전에는 샌드박스와 사건 순번도 포함한다.

`POST /api/ai/chat`의 선택 필드 `comparison`에 scenario, version과 D의 reservationNo를 보낸다. 서버가 같은 자료를 다시 구성해 버전과 질문을 확인한다. 불일치 시 비용 예약 전에 409 AX_CHANGED로 거절한다. 비교 질의에서는 이미 조회한 근거만 전달하고 후속 콜백과 이전 대화를 제외한다. 일반 채팅은 기존의 도구 선택 경로를 사용한다. 무료 경로는 질문의 예약번호를 가리고 준비된 근거만 제공한다.

수동 측정은 자료 준비 직후부터 완료 버튼까지 브라우저의 단조 시계로 잰다. 계측 제어 버튼을 제외한 클릭과 최상위 메뉴 해시 변경을 따로 집계한다. AI 시간은 질의 POST 직전부터 응답 해석 후까지이며 서버 처리 시간과 구분한다. 두 측정값은 시나리오와 예약번호별로 현재 워크스페이스 메모리에 남는다.
