#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
chmod 644 roles.sql Caddyfile
umask 077
set -C
site=${1:-localhost}
if [[ $site != localhost && ! $site =~ ^[a-zA-Z0-9-]+(\.[a-zA-Z0-9-]+)+$ ]]; then
    echo "도메인만 입력하세요. 예: ./init.sh hotel.example.org" >&2
    exit 1
fi
admin=$(openssl rand -hex 32)
owner=$(openssl rand -hex 32)
app=$(openssl rand -hex 32)
{
    if [[ $site == localhost ]]; then
        echo 'SITE_ADDRESS=http://localhost'
    else
        printf 'SITE_ADDRESS=%s\nBIND_IP=0.0.0.0\nHTTP_PORT=80\nHTTPS_PORT=443\n' "$site"
    fi
    printf 'DB_ADMIN_PASSWORD=%s\nHOTEL_OWNER_PASSWORD=%s\nHOTEL_APP_PASSWORD=%s\n' "$admin" "$owner" "$app"
    echo 'HF_PAID_SWITCH_THRESHOLD_USD=0'
    echo 'HF_MONTHLY_CREDIT_USD=0'
    echo 'HF_PAID_API_KEY='
    echo 'HF_PAID_MODEL='
    echo 'HF_PAID_INPUT_USD_PER_MILLION_TOKENS='
    echo 'HF_PAID_OUTPUT_USD_PER_MILLION_TOKENS='
    echo 'HF_FREE_API_KEY='
    echo 'HF_FREE_MODEL='
    echo 'HF_FREE_INPUT_USD_PER_MILLION_TOKENS='
    echo 'HF_FREE_OUTPUT_USD_PER_MILLION_TOKENS='
} > .env
echo "deploy/.env 생성 완료. 기존 DB를 다시 사용할 때 이 파일을 보존하세요."
