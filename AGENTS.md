# HotelFlow AX 공통 작업 지침

Codex, Antigravity 등 모든 도구와 새 계정에 적용한다. 이전 대화나 개인 메모에 의존하지 않는다.

## 시작 전

1. [HANDOFF](docs/HANDOFF.md) → [REQUIREMENTS](docs/REQUIREMENTS.md) → [BUSINESS_RULES](docs/BUSINESS_RULES.md) → [ARCHITECTURE](docs/ARCHITECTURE.md)를 **매 작업 전에 반드시 읽는다**. 현재 Phase, 대상 요구사항 ID, 구현 범위, 검증 항목을 정한다.
2. 시뮬레이션 작업은 [SIMULATION](docs/SIMULATION.md), AI·권한·데이터 작업은 [AI_DESIGN](docs/AI_DESIGN.md)과 [SECURITY](docs/SECURITY.md), 배포는 [DEPLOYMENT](docs/DEPLOYMENT.md)를 추가로 읽는다.
3. `git status --short`로 기존 작업을 파악하고 보존한다. 명세가 충돌하면 임의로 정책을 바꾸지 말고 충돌 지점과 영향을 제시한다. 정책 변경은 관련 기준 문서와 경계 테스트를 같은 작업에서 갱신한다.

## 구현 원칙

- `[고객 체험]`은 자율 운영 중인 호텔에 실제 사용자가 예측할 수 없는 외부 이벤트를 1~2클릭으로 발생시키는 최소 인터페이스다. 왼쪽 메뉴에서 현재 운영 화면 위에 모달로 열고 운영 관찰 화면은 탭으로 전환한다. 별도 B2C 홍보 홈페이지, 호텔 소개 랜딩 페이지, 객실 이미지 갤러리, 다단계 결제 마법사나 복잡한 고객용 서비스로 확장하지 않는다.
- [고객 체험 흐름](docs/REQUIREMENTS.md#통합-워크스페이스)을 따른다. 날짜·총인원 검색, 정원 초과 상품을 비활성화한 콤보박스, 내 예약의 빠른 조작을 모달에 둔다. 1예약은 1객실이다. 변경·취소 위약금은 확정 전에 보여 준다. 운영 관찰 기능은 그대로 유지하고 `sandbox.hotel_name`을 공통 상단 헤더·예약 확인서·AI 응답에 반영한다.
- `[예약]` 또는 `[현장 방문]` 한 번으로 백엔드가 해당 업무와 모의결제를 한 트랜잭션에서 즉시 자동 처리한다. 별도 결제창, 카드번호 입력 팝업, 추가 결제 확인 단계, 프론트엔드의 별도 결제 요청을 금지한다.
- 한국어 UI와 문서, Java 21 / Spring Boot 3.5.x / Maven Wrapper / MyBatis 3.0.x / PostgreSQL / Flyway / Spring Security / Springdoc OpenAPI / SSE, Spring AI 1.1.x Google GenAI, React / TypeScript / Vite를 유지한다. 적용된 마이그레이션은 수정하지 않고 새 버전을 추가한다.
- 공유 기준정보와 체험자 업무 행을 분리한다. 서버 세션의 `sandbox_id`를 조회·변경·조인·캐시·이벤트·Tool에 모두 적용한다. 비용과 관리자 제어는 서버 전역이다. 실제 시간과 가상 시간을 섞지 않는다.
- 실제 사용자와 가상 고객의 동일 업무는 반드시 같은 도메인 서비스와 검증 로직을 거친다. 새 시계는 RUNNING 1x(초당 20분)다. 고객 체험 모달이 재생 중 열리면 UI가 일시정지하고 제출·닫기 때 재개한다. 수동 정지는 유지한다. 도메인 명령은 실행 중에도 처리하며 사용자 우선권을 두지 않는다. 가상 행위자는 업무 서비스를 통해서만 상태를 바꾸며 LLM을 호출하거나 DB를 직접 변경하지 않는다. USER 예약 임의 취소·퇴실, 중복 확보, 시간만으로 공실 처리, 미입실 즉시 노쇼 처리를 금지한다.
- 모든 이벤트 로그·SSE·프로세스 추적에 서버가 판정한 실행 주체 `actor_type`(`USER`, `VIRTUAL_GUEST`, `VIRTUAL_STAFF`, `SYSTEM`)을 남긴다. 예약 생성자와 후속 사건의 실행 주체를 구분한다. 상태 변경·자원 경쟁·예약 충돌·청소 병목의 인과관계를 SSE로 실시간 추적할 수 있어야 한다.
- AI에는 읽기 전용 허용 Tool만 제공한다. SQL 생성·실행, 업무 변경, 승인 토큰, 예산 우회, 모델 코드 하드코딩을 금지한다. 실제 키·개인정보·결제 원문을 코드, 프런트 번들, 커밋, 로그, 테스트 결과에 남기지 않는다.
- [범위 제외 목록](docs/REQUIREMENTS.md#제외-범위)을 지킨다. 실제 결제·OTA, 직원 로그인·역할 전환, 수동 직원 업무, 벡터 DB, MCP 등은 구현하지 않는다.

## 종료 전

- 사용자 개입과 자동 운영이 맞물리는 변경은 [동시 개입 검수](docs/TEST_REPORT.md#동시-개입-검수)를 수행한다. 실제 DB에서 잠금·오버부킹 및 중복 배정 방지와 충돌 이후 시계·후속 사건의 정상 진행을 함께 확인한다.
- [README](README.md)의 DB 기동, `backend/`의 `./mvnw clean verify`, `frontend/`의 `npm ci && npm run build`와 대상 기능 검증을 수행한다. 정상·거부·경계·동시성·교차 샌드박스 사례 중 해당 항목을 포함한다.
- Phase 완료 시 **[HANDOFF](docs/HANDOFF.md), [DEVELOPMENT_LOG](docs/DEVELOPMENT_LOG.md), [TEST_REPORT](docs/TEST_REPORT.md)를 모두 갱신한다.** 완료와 계획을 분리하고 변경 이유·대안, 실행 명령·결과·미검증 사유, 다음 진입 조건을 기록한다. 미실행 검증을 통과 처리하지 않는다.
- 작업을 재개할 수 있도록 기능별 검증 후 변경 내용을 작은 단위로 로컬 커밋한다. 사용자가 별도 모델에 맡긴 GitHub 푸시는 수행하지 않는다. 강제 푸시는 하지 않는다. 비밀값과 빌드 산출물은 제외한다.
- 변경 목록, 미추적 파일, 비밀 포함 여부와 문서 간 수치·상태·경로 일치를 다시 확인한다.
