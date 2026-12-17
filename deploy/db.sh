#!/usr/bin/env bash
# Run from deploy/. Use a separate, empty database for every restore.
set -euo pipefail
umask 077
fail() { echo "$*" >&2; exit 1; }
[[ -f ./compose.yaml && -f ./roles.sql ]] || fail 'deploy 디렉터리에서 실행하세요.'

remote=false
if [[ ${1:-} == --remote ]]; then remote=true; shift; fi
case "$#:${1:-}" in
    1:report|2:snapshot|2:backup|2:restore) ;;
    *) fail '사용법: ./db.sh [--remote] report | snapshot FILE.dump | backup FILE.dump | restore FILE.dump' ;;
esac

if $remote; then
    # Use local PostgreSQL 17+ tools and libpq password file, never a password in argv.
    : "${PGHOST:?}" "${PGUSER:?}" "${PGDATABASE:?}" "${PGPASSFILE:?}"
    [[ $PGHOST =~ ^[a-zA-Z0-9.-]+$ && $PGDATABASE =~ ^[a-zA-Z0-9_-]+$ ]] || fail '직접 연결 호스트와 DB 이름을 확인하세요.'
    unset PGPASSWORD PGSERVICE PGHOSTADDR
    export PGSSLMODE=verify-full PGSSLROOTCERT="${PGSSLROOTCERT:-system}" PGCONNECT_TIMEOUT=10
    runner=()
else
    PGDATABASE=hotel_flow
    runner=(docker compose exec -T -e PGUSER=hotel_owner -e PGDATABASE=hotel_flow postgres)
fi
query() { "${runner[@]}" psql -X -w -qAt -v ON_ERROR_STOP=1 "$@"; }

if [[ $1 == report ]]; then
    query <<'SQL'
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SELECT 'flyway',version,success FROM public.flyway_schema_history ORDER BY installed_rank DESC LIMIT 1;
SELECT 'sandbox',count(*) FROM hotel.sandbox;
SELECT 'reservation',count(*) FROM hotel.reservation;
SELECT 'payment',count(*) FROM hotel.payment_transaction;
SELECT 'events',count(*) FROM hotel.domain_event_log;
SELECT 'queue',count(*) FROM hotel.simulation_event;
SELECT 'chat',count(*) FROM hotel.ai_chat_message;
SELECT 'usage',count(*) FROM hotel.ai_usage_log;
SELECT 'unsettled',count(*) FROM hotel.ai_usage_log WHERE state IN ('RESERVED','SENDING','UNKNOWN');
SELECT 'budget',period,spent,reserved,paid_locked,stopped FROM hotel.ai_budget_state;
COMMIT;
SQL
    exit 0
fi

file=$2
[[ $file == *.dump ]] || fail '파일명은 .dump로 끝나야 합니다.'
if ! $remote && [[ $1 != snapshot ]]; then
    running=$(docker compose ps --status running -q api)
    [[ -z $running ]] || fail '먼저 docker compose stop web api 로 쓰기를 멈추세요.'
fi
if [[ $1 == backup || $1 == snapshot ]]; then
    [[ ! -e $file && ! -e $file.sha256 ]] || fail '기존 백업은 덮어쓰지 않습니다.'
    query -c 'SELECT 1 FROM hotel.sandbox LIMIT 1' >/dev/null
    tmp=$(mktemp -- "$file.XXXXXXXX")
    trap 'rm -f -- "$tmp"' EXIT
    "${runner[@]}" pg_dump -w -Fc --no-owner --no-privileges > "$tmp"
    [[ -s $tmp ]] || fail '백업이 비어 있습니다.'
    ln -- "$tmp" "$file"
    (set -C; sha256sum < "$file" > "$file.sha256")
    echo '백업 완료. .dump와 .dump.sha256을 함께 보관하세요.'
else
    [[ -s $file && -s $file.sha256 ]] || fail '백업 또는 체크섬 파일이 없습니다.'
    checksum=$(sha256sum < "$file")
    [[ $checksum == "$(< "$file.sha256")" ]] || fail '체크섬이 다릅니다. 복원을 중단합니다.'
    empty=$(query -c "SELECT to_regnamespace('hotel') IS NULL AND NOT EXISTS
        (SELECT FROM pg_class WHERE relnamespace='public'::regnamespace AND relkind IN ('r','p','S','v','m','f'))")
    [[ $empty == t ]] || fail '새 빈 DB에만 복원할 수 있습니다.'
    "${runner[@]}" pg_restore -w --no-owner --no-privileges --single-transaction --exit-on-error -d "$PGDATABASE" < "$file"
    echo '복원 완료. API 시작 전 report 결과를 원본과 비교하세요.'
fi
