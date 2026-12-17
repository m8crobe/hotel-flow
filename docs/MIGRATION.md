# AWS 무료 플랜 종료 전 서버 옮기기

**먼저 [운영 기록 양식](../deploy/record.example.md)을 비공개로 복사한다.** AWS에 배포할 때 서버 위치, 배포한 Git 커밋, 도메인, 무료 종료일, 백업 위치를 적는다. 서버를 바꿔도 같은 도메인을 유지하려면 처음부터 직접 관리하는 도메인을 쓰는 편이 좋다.

## 언제, 무엇을 옮길까

- AWS Billing에서 매달 잔여 크레딧과 만료일을 확인한다. **크레딧 소진과 무료 기간 종료 중 빠른 시점**을 기준으로 한 달 이상 여유를 두고 빈 서버에서 복원을 연습한다. 같은 계정의 다른 앱 사용량, EC2, 디스크, 공인 IPv4, 전송량과 백업 비용도 확인한다. 종료 후 접근이나 자동 복구를 전제로 하지 않는다.
- **데모를 새로 시작**해도 되면 아래 첫 설치만 진행한다. 기존 예약, 채팅, 전역 AI 지출·중단 기록까지 초기화되므로 원본을 별도 보관하고 비용 확인 전까지 유료 경로는 닫아 둔다.
- **예약과 대화를 유지**하려면 PostgreSQL 전체를 옮긴다. 원본과 같은 커밋을 사용하고 업그레이드는 이전 성공 후 별도로 한다. 새 VM에는 같은 Docker 구성을 쓰는 것이 가장 단순하다. 서버 관리를 줄이려면 [관리형 DB로 전환](#관리형-db로-전환)을 따른다.
- 브라우저의 `sandbox_token`은 **프로토콜·호스트명·포트**에 묶여 있다. DB에는 해시만 있어 주소가 바뀌거나 브라우저 데이터가 지워지면 예전 토큰을 복구할 수 없다. 같은 브라우저와 주소를 유지해도 실제 14일 비활성 만료와 100개 기본 상한 정리는 계속 적용된다. 토큰을 URL, 문서 또는 로그에 옮기지 않는다.

## 첫 설치

Linux VM에서 Docker Engine, Compose v2(`--wait` 지원), Bash, OpenSSL, GNU coreutils를 준비한다. 저장소에서 배포할 커밋을 체크아웃한 뒤 **이 문서의 모든 명령은 `deploy/`에서** 실행한다. 루트 개발용 Compose와 별도 프로젝트다.

```bash
cd deploy
cp -n record.example.md record.local.md
./init.sh hotel.example.org
docker compose config --quiet
docker compose build
```

- 실제 도메인을 입력하기 전에 DNS 설정 권한과 VM 비용을 확인한다. 로컬 연습은 도메인 없이 `./init.sh`를 실행하고 `http://localhost:8088`을 쓴다. 두 방식 중 하나만 실행한다. 공개용 설정은 80·443을 열고 Caddy가 도메인 인증서를 발급한다. DNS A와 사용하는 경우 AAAA도 서버로 연결한다. SSH 접근은 관리 IP로 제한하고 5432·8090은 공개하지 않는다. 프록시나 CDN을 앞에 추가하면 신뢰할 IP 설정을 재검토한다.
- `deploy/.env`는 자동 생성되며 기존 파일을 덮어쓰지 않는다. DB 비밀번호는 빈 볼륨의 첫 설치에 적용된다. 기존 볼륨에는 원래 설정을 보존한다. 새 DB로 옮길 때는 새 자격 증명을 생성한다. `docker compose config` 원문에는 비밀이 포함될 수 있다. 사설망 대역이 충돌하면 시작 전 `EDGE_PREFIX`를 사용하지 않는 사설 /24의 첫 세 옥텟으로 설정한다.
- API는 유료 한도 0, 키 없음으로 시작한다. 무료 Gemini를 별도로 승인해 켜는 경우에만 `HF_FREE_`로 시작하는 네 값을 [배포 가이드](DEPLOYMENT.md)의 `GEMINI_FREE_` 항목에 맞춰 설정하고 API를 다시 생성한다. 호스트의 일반 Gemini 키는 자동 전달하지 않는다.

**새로 시작할 때만** 아래를 실행한다. 기존 데이터를 옮길 때는 먼저 DB만 시작해야 한다.

```bash
docker compose up -d --wait
docker compose ps
./db.sh report
```

Flyway가 빈 DB에 테이블을 만들고 첫 체험 접속 시 샌드박스를 생성한다. 실제 주소에서 `/`와 `/api/health`를 확인한다. 단일 호스트 구성은 관리자·Actuator 경로를 외부에 공개하지 않는다.

## 평소 백업과 이전 당일

평소에는 서비스가 실행 중이어도 `snapshot`으로 백업할 수 있다. 아래 명령은 한 번 실행한다. 정기 실행은 배포할 서버의 스케줄러에서 주기, 실패 알림, 보존 기한을 정한 뒤 등록한다.

```bash
install -d -m 700 "$HOME/hotel-backups"
./db.sh snapshot "$HOME/hotel-backups/$(date -u +%Y%m%dT%H%M%SZ).dump"
```

`.dump`는 암호화되지 않은 PostgreSQL 아카이브다. 예약 메모와 채팅이 포함된다. `.dump.sha256`은 전송 오류를 검사하며 출처를 보증하지 않는다. 둘을 신뢰할 수 있는 암호화 저장소에 함께 보관하고 **AWS 계정 밖에도 사본을 둔다.** Git, 메신저, 공개 버킷에 올리지 않는다. 백업 보존 기한을 정하고 만료 데이터를 복구하지 않도록 유의한다.

### 기존 서버에서 마지막 백업

새 서버와 DNS 변경을 미리 준비한다. 가능하면 이전 하루 전 DNS TTL을 줄인다. 점검 중에는 새 쓰기와 자동 시계를 막는다.

```bash
set -eu
umask 077
out="$HOME/hotel-backups/$(date -u +%Y%m%dT%H%M%SZ)"
mkdir -p "$out"
docker compose stop web api
./db.sh report > "$out/source.txt"
./db.sh backup "$out/hotel.dump"
cat "$out/source.txt"
```

`flyway`의 성공 여부, `unsettled`와 `budget`을 확인한다. 미정산 기록이 있으면 원인을 확인하고 지급·과금 확인 전까지 외부 AI를 꺼 둔다. 집계 행에는 토큰이나 고객명이 없다. `hotel.dump`, `hotel.dump.sha256`, `source.txt` 세 파일을 SSH 등으로 새 서버의 비공개 `$HOME/hotel-transfer/` 폴더에 전송한다. DB 볼륨 자체나 원본 비밀번호는 복사할 필요가 없다.

### 새 Docker 서버에서 복원

첫 설치의 빌드까지만 마치고 **비어 있는 전용 DB**를 사용한다. 기존 볼륨을 지우지 않는다.

```bash
set -eu
umask 077
inbox="$HOME/hotel-transfer"
docker compose up -d --wait postgres
./db.sh restore "$inbox/hotel.dump"
./db.sh report > "$inbox/target.txt"
diff -u "$inbox/source.txt" "$inbox/target.txt"
```

체크섬이 다르거나 `hotel` 스키마 또는 `public` 테이블 등이 이미 있으면 복원이 거부된다. 복원은 단일 트랜잭션이며 DB 소유권과 권한은 대상 설정을 따른다. **차이가 없을 때만** `docker compose up -d --wait`를 실행한다. 앱 시작 후에는 만료 정리와 가상 시계가 동작해 집계가 달라질 수 있다.

## 관리형 DB로 전환

예를 들어 Neon PostgreSQL + Render API + Cloudflare Pages를 검토할 수 있다. 이전 시점에 무료 조건, 휴면, 연결 수, 저장 용량을 다시 확인한다. 빈 PostgreSQL 17 전용 DB와 `btree_gist` 사용 권한, 직접 접속 주소, DB 소유자 권한을 준비한다. 기존 앱과 새 앱 모두 중지한다. `--remote`에서는 원격 앱이 멈췄는지 자동 확인할 수 없다.

PostgreSQL 17 클라이언트(`psql`, `pg_dump`, `pg_restore`)에서 다음과 같이 진행한다. 접속 정보는 예시를 교체한다. 비밀번호는 비공개 파일에 `호스트:포트:DB:사용자:비밀번호` 형식으로 저장한다. TLS 호스트 검증을 유지하고, 별도 CA가 필요하면 `PGSSLROOTCERT`에 CA 파일 경로를 지정한다.

```bash
set -eu
umask 077
export PGHOST=db.example.org PGPORT=5432 PGUSER=hotel_owner PGDATABASE=hotel_flow
export PGPASSFILE="$HOME/hotel.pgpass"
chmod 600 "$PGPASSFILE"
inbox="$HOME/hotel-transfer"
./db.sh --remote restore "$inbox/hotel.dump"
./db.sh --remote report > "$inbox/target.txt"
diff -u "$inbox/source.txt" "$inbox/target.txt"
```

- 역할과 권한은 덤프에 포함하지 않는다. 대상에서 앱 역할을 따로 만들고 소유자로 `hotel` 스키마 USAGE, 기존 테이블 SELECT·INSERT·UPDATE·DELETE, 시퀀스 USAGE·SELECT와 향후 객체 기본 권한을 부여한다. [로컬 역할 예시](../deploy/roles.sql)는 새 Docker DB 전용이다.
- [Render 설정](../render.yaml)에 TLS JDBC URL, 앱 계정, Flyway 소유자 접속 정보, 정확한 `FRONTEND_ORIGINS`를 설정한다. 정적 호스팅은 `frontend`에서 `VITE_API_BASE_URL`을 새 API의 HTTPS 출처로 지정해 `npm ci && npm run build` 후 `dist`를 배포한다. 상세 설정은 [배포 가이드](DEPLOYMENT.md)를 따른다.
- 다음 이전에도 `./db.sh --remote backup`을 사용할 수 있다. PG 버전 변경 시에는 소스와 대상 버전에 맞는 클라이언트로 복원을 먼저 검증한다.

## 전환과 복귀

1. 두 서버에서 쓰기가 동시에 발생하지 않도록 기존 서버는 중지 상태로 둔다. 새 DNS 적용 전후에 인증서, 화면, `/api/health`, 기존 브라우저 세션, 예약과 처리 이력, 실시간 갱신·재연결, AI 대화 및 비용 차단을 확인한다.
2. 검증 실패 시 새 서버를 멈춘다. 새 쓰기가 없다면 DNS를 되돌리고 기존 서버에서 `docker compose up -d --wait`로 재개한다. 새 쓰기가 있었다면 새 DB를 먼저 백업하고 변경분을 대조해 보존할 DB를 결정한다. 원본에 바로 덮어쓰지 않는다.
3. 성공 후 운영 기록에 시각, 커밋, 비교 결과, 복귀 가능 기한을 남긴다. 새 환경의 외부 백업을 확인한 뒤 HotelFlow 전용 인스턴스, 볼륨, 스냅샷, 고정 IP와 불필요한 키만 정리한다. 공유 리소스와 다른 프로젝트는 유지한다. DNS TTL과 비용 알림을 다시 확인한다.
