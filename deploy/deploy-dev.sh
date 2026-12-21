#!/usr/bin/env bash
set -euo pipefail
umask 077

cd "$(dirname -- "${BASH_SOURCE[0]}")/.."

target="${RUNTAEHO_DEV_SSH_TARGET:-taeho@192.168.0.139}"
port="${RUNTAEHO_DEV_SSH_PORT:-300}"
app_dir=/home/taeho/app
jar=build/libs/running-1.0.0.jar
ssh_options=(-o StrictHostKeyChecking=yes)
if [[ -n "${RUNTAEHO_DEV_SSH_SOCKET:-}" ]]; then
    ssh_options+=(-o "ControlPath=$RUNTAEHO_DEV_SSH_SOCKET")
fi

if [[ -z "${JAVA_HOME:-}" && -x /usr/libexec/java_home ]]; then
    export JAVA_HOME
    JAVA_HOME=$(/usr/libexec/java_home -v 17)
fi

./gradlew test
for resource in AppleCredential.json AppleOAuthPrivateKey.p8 GoogleCredential.json; do
    if [[ ! -s "src/main/resources/credentials/$resource" ]]; then
        printf 'Missing local login resource: %s\n' "$resource" >&2
        exit 1
    fi
done
./gradlew bootJar
chmod 600 "$jar"

checksum=$(shasum -a 256 "$jar")
checksum=${checksum%% *}
version="dev-$(git rev-parse --short=12 HEAD)-${checksum:0:12}"

upload=$(ssh "${ssh_options[@]}" -p "$port" "$target" \
    "umask 077; mktemp '$app_dir/.running-upload.XXXXXXXX'")
if [[ ! "$upload" =~ ^/home/taeho/app/\.running-upload\.[[:alnum:]]{8}$ ]]; then
    printf 'Unexpected upload path from the development server.\n' >&2
    exit 1
fi

cleanup_upload() {
    ssh "${ssh_options[@]}" -p "$port" "$target" "rm -f -- '$upload'" </dev/null || true
}
trap cleanup_upload EXIT

scp "${ssh_options[@]}" -P "$port" "$jar" "$target:$upload"

tty_option=()
if [[ -t 0 ]]; then
    tty_option=(-t)
fi

ssh "${tty_option[@]}" "${ssh_options[@]}" -p "$port" "$target" "$(cat <<REMOTE
set -eu
umask 077
cd '$app_dir'
exec 9>.dev-deploy.lock
flock -n 9
printf '%s  %s\n' '$checksum' '$upload' | sha256sum --check --status
test -x ./blue-green-deploy.sh
sudo -v
active=\$(curl -kfsS --max-time 5 https://127.0.0.1:12643/active-type)

backup=\$(mktemp -d /home/taeho/.running-dev-backup.XXXXXXXX)
cp -p running-1.0.0.jar "\$backup/running-1.0.0.jar"
printf 'Previous JAR backup: %s\n' "\$backup"
mv -f -- '$upload' running-1.0.0.jar
if ! ./blue-green-deploy.sh '$version'; then
    if [ "\$(curl -kfsS --max-time 5 https://127.0.0.1:12643/active-type)" = "\$active" ]; then
        cp -p "\$backup/running-1.0.0.jar" '$upload'
        mv -f -- '$upload' running-1.0.0.jar
    fi
    printf 'Deployment failed. Previous JAR is in %s\n' "\$backup" >&2
    exit 1
fi
REMOTE
)"

trap - EXIT
