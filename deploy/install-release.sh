#!/usr/bin/env bash
# Install from the existing EC2 checkout as its owner, after production is published.
set -euo pipefail
cd "$(dirname "$0")/.."
[[ $PWD == "$HOME/hotel-flow" && -s deploy/.env ]] || {
    echo '기존 EC2의 ~/hotel-flow 및 deploy/.env를 확인하세요.' >&2
    exit 1
}
export LC_ALL=C
command -v crontab >/dev/null
systemctl is-active --quiet cron
sudo -n docker compose version
state="$HOME/.local/state/hotelflow"
mkdir -p -m 700 "$state"
exec 8>"$state/install.lock"
flock -n 8 || exit 1
job='*/5 * * * * cd "$HOME/hotel-flow" && bash deploy/release.sh 2>&1 | logger -t hotelflow-release'
temp=$(mktemp -d)
trap 'rm -f "$temp/list" "$temp/error" "$temp/new"; rmdir "$temp"' EXIT
read_jobs() {
    if ! crontab -l > "$temp/list" 2> "$temp/error"; then
        grep -q '^no crontab for ' "$temp/error" || { cat "$temp/error" >&2; exit 1; }
    fi
}
read_jobs
bash deploy/release.sh
[[ -s "$state/current" && $(<"$state/current") == "$(git rev-parse HEAD)" ]]
read_jobs
if ! grep -Fxq "$job" "$temp/list"; then
    cat "$temp/list" > "$temp/new"
    printf '\n%s\n' "$job" >> "$temp/new"
    crontab "$temp/new"
fi
read_jobs
grep -Fxq "$job" "$temp/list"
echo "배포 확인 완료 $(git rev-parse --short=7 HEAD) · 5분마다 production 확인"
