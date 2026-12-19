#!/usr/bin/env bash
# Run as the EC2 checkout owner. Only the Docker commands need sudo.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
state="$HOME/.local/state/hotelflow"
mkdir -p "$state"
exec 9>"$state/lock"
flock -n 9 || exit 0
export GIT_TERMINAL_PROMPT=0
if [[ -f "$HOME/.ssh/hotelflow_read" ]]; then
    export GIT_SSH_COMMAND='ssh -i ~/.ssh/hotelflow_read -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=yes'
    remote=git@github.com:m8crobe/hotel-flow.git
else
    remote=origin
fi
git fetch -q --no-tags "$remote" refs/heads/main:refs/remotes/origin/main refs/heads/production:refs/remotes/origin/production
target=$(git rev-parse refs/remotes/origin/production)
git merge-base --is-ancestor "$target" refs/remotes/origin/main || { echo '배포 커밋이 main에 없습니다.' >&2; exit 1; }
if [[ -f "$state/current" && $(<"$state/current") == "$target" ]]; then exit 0; fi
if [[ -f "$state/attempt" && $(<"$state/attempt") == "$target" ]]; then
    echo "이전 배포 상태를 확인하세요. $target" >&2
    exit 1
fi
[[ $(git branch --show-current) == main && -z $(git status --porcelain --untracked-files=no) ]]
git merge-base --is-ancestor HEAD "$target"
[[ -s deploy/.env && ! -e frontend/public/release.txt ]]
git merge --ff-only "$target"
[[ ! -e frontend/public/release.txt && ! -L frontend/public/release.txt ]]
printf '%s\n' "$target" > "$state/attempt"
printf '%s\n' "$target" > frontend/public/release.txt
trap 'rm -f frontend/public/release.txt' EXIT
(
    cd deploy
    sudo -n docker compose config --quiet
    sudo -n docker compose build api
    sudo -n docker compose build web
    mkdir -p "$HOME/hotel-backups"
    sudo -n ./db.sh snapshot "$HOME/hotel-backups/$(date -u +%Y%m%dT%H%M%SZ)-$target.dump"
    sudo -n docker compose up -d --wait --wait-timeout 180 --no-deps api web
    sudo -n docker compose exec -T web wget -Y off -qO- http://api:8090/api/health | grep -q '"UP"'
    [[ $(sudo -n docker compose exec -T web cat /srv/release.txt) == "$target" ]]
)
mv "$state/attempt" "$state/current"
echo "배포 완료 $target"
