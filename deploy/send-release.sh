#!/usr/bin/env bash
set -euo pipefail
umask 077
: "${DEPLOY_PASSWORD:?Set production secret DEPLOY_PASSWORD}"
: "${DEPLOY_HOST:?}" "${DEPLOY_PORT:?}" "${DEPLOY_USER:?}" "${DEPLOY_KNOWN_HOSTS:?}"
[[ $(gh api "repos/$GITHUB_REPOSITORY/commits/main" --jq .sha) == "$GITHUB_SHA" ]] ||
    { echo 'main changed. Start a new run.' >&2; exit 1; }
unset GH_TOKEN
password=$DEPLOY_PASSWORD
admin=${SUDO_PASSWORD:-$password}
unset DEPLOY_PASSWORD SUDO_PASSWORD
command -v sshpass >/dev/null || { sudo apt-get update -qq && sudo apt-get install -y sshpass; }
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
printf '%s\n' "$DEPLOY_KNOWN_HOSTS" > "$tmp/hosts"
target="$DEPLOY_USER@$DEPLOY_HOST"
opts=(-o "Port=$DEPLOY_PORT" -o "UserKnownHostsFile=$tmp/hosts" -o StrictHostKeyChecking=yes
      -o PreferredAuthentications=password -o NumberOfPasswordPrompts=1 -o ConnectTimeout=15)
remote() { sshpass -d 3 ssh "${opts[@]}" "$target" "$@" 3<<<"$password"; }
stage=$(remote 'mktemp -d /home/taeho/release.XXXXXXXX')
[[ $stage =~ ^/home/taeho/release\.[a-zA-Z0-9]+$ ]]
jar=build/libs/running-1.0.0.jar
sha=$(sha256sum "$jar" | cut -d' ' -f1)
sshpass -d 3 scp "${opts[@]}" "$jar" Dockerfile deploy/{release.sh,carry_credentials.py,blue-green-deploy.sh} "$target:$stage/" 3<<<"$password"
remote "cd '$stage' && bash release.sh '$GITHUB_SHA' '$sha'" <<<"$admin"
base=https://dev-api-run-taeho.com
[[ $(curl -fsS --max-time 15 "$base/healthy-check") == running-backend ]]
[[ $(curl -sS --max-time 15 -o /dev/null -w '%{http_code}' "$base/api/v1/terms") == 401 ]]
[[ $(curl -fsS --max-time 15 "$base/active-type") == "$(remote "cat '$stage/active'")" ]]
echo "Verified production $GITHUB_SHA"
