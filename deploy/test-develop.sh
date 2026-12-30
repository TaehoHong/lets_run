#!/usr/bin/env bash
# Run the actual switch logic against a disposable filesystem and fake processes.
set -euo pipefail
cd "$(dirname "$0")"
root=$(mktemp -d)
trap 'rm -rf "$root"' EXIT
mkdir -p "$root"/{bin,sites-available,sites-enabled,app-dev/worker}
export root PATH="$root/bin:$PATH"
site="$root/sites-available/runtaeho-develop"
cp nginx/runtaeho-develop.conf.example "$site"
touch "$root/app-dev/.env.develop" "$root/app-dev/Dockerfile"
echo isolated > "$root/app-dev/network"
sed -e "s|/home/taeho/app-dev|$root/app-dev|g" -e "s|/etc/nginx/|$root/|g" \
    blue-green-deploy-develop.sh > "$root/switch"
cat > "$root/bin/tool" <<'EOF'
#!/usr/bin/env bash
set -eu
echo "$(basename "$0") $*" >> "$root/log"
site="$root/sites-available/runtaeho-develop"
case "$(basename "$0")" in
    docker)
        case "$1" in
            run) echo "$*" | grep -q 'SPRING_PROFILES_ACTIVE=develop' ;;
            inspect)
                if [[ "$*" == *Config.Image* ]]; then echo "${BLUE_IMAGE:-unknown}"; else echo 0; fi ;;
        esac ;;
    curl)
        if [[ ${SLOW_START:-0} == 1 && "$*" == *:12652/healthy-check ]]; then
            echo probe >> "$root/startup"
            [[ $(wc -l < "$root/startup") -gt 43 ]] || exit 1
        fi
        [[ ${UNHEALTHY:-0} == 0 || "$*" == *:12653/* ]] || exit 1
        if [[ ${OLD_503:-0} == 1 && "$*" == */healthy-check &&
              ( "$*" == *:12652/* || ( "$*" == *:12653/* && $(cat "$root/live") == blue ) ) ]]; then
            [[ "$*" == *http_code* ]] || exit 22
            echo unavailable:503
        elif [[ "$*" == */healthy-check ]]; then echo running-backend-develop
        elif [[ "$*" == *:12652/* ]]; then echo blue
        elif [[ "$*" == *:12654/* ]]; then echo green
        else cat "$root/live"; fi ;;
    nginx) [[ ${INVALID:-0} == 0 ]] ;;
    systemctl)
        [[ ${RELOAD_FAIL:-0} == 0 ]] || exit 1
        if grep -q ':12652;' "$site"; then echo blue; else echo green; fi > "$root/live" ;;
    flock|sleep) ;;
esac
EOF
chmod +x "$root/bin/tool"
for tool in flock docker curl nginx systemctl sleep; do ln -s tool "$root/bin/$tool"; done
if ! command -v shasum >/dev/null; then
    printf '%s\n' '#!/bin/sh' 'exec sha256sum "$3"' > "$root/bin/shasum"
    chmod +x "$root/bin/shasum"
fi
sha=1111111111111111111111111111111111111111
digest=50d858e0985ecc7f60418aaf0cc5ab587f42c2570a884095a9e8ccacd0f6545c
deploy() { printf example | bash "$root/switch" "$sha" "$digest"; }
reject() { if "$@"; then echo "unexpected success" >&2; exit 1; fi; }
cat > "$root/bin/mock-sudo" <<'EOF'
#!/bin/sh
printf '%s\n' "$*"
EOF
chmod +x "$root/bin/mock-sudo"
sed 's|/usr/bin/sudo|mock-sudo|' develop-ssh-command.sh > "$root/forced"
[[ $(SSH_ORIGINAL_COMMAND="deploy $sha $digest" bash "$root/forced") == "-n -- /home/taeho/app-dev/blue-green-deploy.sh $sha $digest" ]]
SSH_ORIGINAL_COMMAND="deploy $sha $digest extra" reject bash "$root/forced"
SSH_ORIGINAL_COMMAND="id" reject bash "$root/forced"
mkdir "$root/app-dev/google"
echo '{}' > "$root/app-dev/google/GoogleCredential.json"
mkdir "$root/app-dev/apple"
echo '{}' > "$root/app-dev/apple/AppleCredential.json"
reject deploy
echo synthetic > "$root/app-dev/apple/AppleOAuthPrivateKey.p8"
mv "$root/app-dev/google/GoogleCredential.json" "$root/app-dev/google/absent"
reject deploy
mv "$root/app-dev/google/absent" "$root/app-dev/google/GoogleCredential.json"
reject bash "$root/switch" "$sha" "$digest" < /dev/null
echo 'SPRING_DATASOURCE_URL=invalid' > "$root/app-dev/.env.develop"
reject deploy
echo 'GARMIN_ENABLED=true' > "$root/app-dev/.env.develop"
reject deploy
echo 'GARMIN_ENABLED=false' > "$root/app-dev/.env.develop"
INVALID=1 reject deploy
[[ ! -L "$root/sites-enabled/default" ]]
SLOW_START=1 deploy
grep -Fq -- "--mount type=bind,source=$root/app-dev/google,target=/run/runtaeho-google,readonly" "$root/log"
grep -Fq -- "--mount type=bind,source=$root/app-dev/apple,target=/run/runtaeho-apple,readonly" "$root/log"
[[ $(cat "$root/app-dev/worker/active") == blue ]]
[[ "$root/sites-enabled/default" -ef "$site" ]]
if grep -Fq 'runtaeho-billing' "$root/log"; then exit 1; fi
mkdir -p "$root/app-dev/billing/config"
ln -s ../google "$root/app-dev/billing/keys"
echo synthetic-secret > "$root/app-dev/billing/config/encryption-key"
reject deploy
unlink "$root/app-dev/billing/keys"
mkdir "$root/app-dev/billing/keys"
mv "$root/app-dev/billing/config/encryption-key" "$root/absent"
reject deploy
mv "$root/absent" "$root/app-dev/billing/config/encryption-key"
UNHEALTHY=1 reject deploy
INVALID=1 reject deploy
[[ $(cat "$root/live") == blue && $(cat "$root/app-dev/worker/active") == blue ]]
deploy
grep -Fq -- "--mount type=bind,source=$root/app-dev/billing/config,target=/run/runtaeho-config/billing,readonly" "$root/log"
grep -Fq -- "--mount type=bind,source=$root/app-dev/billing/keys,target=/run/runtaeho-billing,readonly" "$root/log"
grep -Fq 'SPRING_CONFIG_IMPORT=configtree:/run/runtaeho-config/' "$root/log"
grep -Fq 'BILLING_APPID=com.runtaeho.runtaeho.dev' "$root/log"
if grep -Fq 'synthetic-secret' "$root/log"; then exit 1; fi
[[ $(cat "$root/live") == green && $(cat "$root/app-dev/worker/active") == green ]]
deploy
[[ $(cat "$root/live") == blue && $(cat "$root/app-dev/worker/active") == blue ]]
RELOAD_FAIL=1 reject deploy
[[ $(cat "$root/live") == blue && $(cat "$root/app-dev/worker/active") == blue ]]
OLD_503=1 reject deploy
export BLUE_IMAGE=running-back-dev:9f619e26e770f5659c549ccf7f62dacbded0fab5
OLD_503=1 INVALID=1 reject deploy
[[ $(cat "$root/live") == blue && $(cat "$root/app-dev/worker/active") == blue ]]
OLD_503=1 deploy
[[ $(cat "$root/live") == green && $(cat "$root/app-dev/worker/active") == green ]]
[[ $(cat "$root/app-dev/app.jar") == example ]]
if grep -Eq '1264[234]|running_back_(blue|green)|/home/taeho/app/' "$root/log"; then exit 1; fi
echo "develop deployment checks passed"
