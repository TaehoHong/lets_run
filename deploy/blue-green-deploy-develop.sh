#!/usr/bin/env bash
# Installed and run as a fixed, root-owned command. Only the JAR arrives on stdin.
set -euo pipefail
umask 077
APP_DIR="/home/taeho/app-dev"
NGINX_CONF="/etc/nginx/sites-available/runtaeho-develop"
link=/etc/nginx/sites-enabled/default
blue=12652 green=12654
[[ $# == 2 && $1 =~ ^[0-9a-f]{40}$ && $2 =~ ^[0-9a-f]{64}$ ]] || exit 2
image="running-back-dev:$1"
cd "$APP_DIR"
exec 9>deploy.lock
flock -n 9
[[ -f .env.develop && -f Dockerfile && -f "$NGINX_CONF" && -d worker ]]
[[ -d google && ! -L google && -f google/GoogleCredential.json && -s google/GoogleCredential.json &&
   ! -L google/GoogleCredential.json ]] || { echo "Invalid Google login file" >&2; exit 1; }
[[ -d apple && ! -L apple ]]
for file in apple/AppleCredential.json apple/AppleOAuthPrivateKey.p8; do
    [[ -f "$file" && -s "$file" && ! -L "$file" ]] || { echo "Invalid Apple login file" >&2; exit 1; }
done
[[ ! -L "$NGINX_CONF" && ! "$NGINX_CONF" -ef /etc/nginx/sites-available/dev-runtaeho ]]
[[ ! -e "$link" && ! -L "$link" || "$link" -ef "$NGINX_CONF" ]] || exit 1
# Reject overrides of Spring, the JVM and the deployer's routing settings.
while IFS= read -r line || [[ -n "$line" ]]; do
    case "$line" in
        ''|\#*) continue ;;
        DB_HOST=*|DB_USER=*|DB_PASSWORD=*|TOKEN_SECRET=*|RUNTAEHO_TEST_LOGIN_ACCOUNTS=*|\
        GARMIN_ENABLED=false|EXPO_ACCESS_TOKEN=*|DEVELOP_PUSH_TARGETS=*) ;;
        *) echo 'Unexpected develop environment setting' >&2; exit 1 ;;
    esac
done < .env.develop
config_args=(--env-file .env.develop)
if [[ -e billing || -L billing ]]; then
    for dir in billing billing/config billing/keys; do
        [[ -d "$dir" && ! -L "$dir" ]] || { echo "Invalid billing directory" >&2; exit 1; }
    done
    [[ -f billing/config/encryption-key && -s billing/config/encryption-key && ! -L billing/config/encryption-key ]] ||
        { echo "Missing billing encryption key" >&2; exit 1; }
    # Only billing.* is imported. Provider keys remain files outside the Spring config tree.
    config_args+=(
        --mount "type=bind,source=$APP_DIR/billing/config,target=/run/runtaeho-config/billing,readonly"
        --mount "type=bind,source=$APP_DIR/billing/keys,target=/run/runtaeho-billing,readonly"
        -e SPRING_CONFIG_IMPORT=configtree:/run/runtaeho-config/
        -e BILLING_APPID=com.runtaeho.runtaeho.dev
    )
fi
network=$(cat network)
[[ $network =~ ^[a-zA-Z0-9_.-]+$ ]]
stage=$(mktemp -d "$APP_DIR/.build.XXXXXXXX")
trap 'rm -rf "$stage"' EXIT
cat > "$stage/app.jar"
[[ $(shasum -a 256 "$stage/app.jar" | cut -d' ' -f1) == "$2" ]] || { echo "Invalid JAR hash" >&2; exit 1; }
cp Dockerfile "$stage/"
active_file="$APP_DIR/worker/active"
mark() {
    echo "$1" > "$active_file.next"
    chmod 644 "$active_file.next"
    mv "$active_file.next" "$active_file"
}
probe() {
    local flags=(-fsS)
    if [[ ${3:-} == status ]]; then flags=(-sS -w ':%{http_code}'); fi
    if [[ "$1" == public ]]; then
        curl "${flags[@]}" --max-time 5 --resolve dev-api-run-taeho.com:12653:127.0.0.1 "https://dev-api-run-taeho.com:12653/$2"
    else
        curl "${flags[@]}" --max-time 5 "http://127.0.0.1:$1/$2"
    fi
}
healthy() {
    [[ "$(probe "$1" healthy-check)" == running-backend-develop && "$(probe "$1" active-type)" == "$2" ]]
}
# The first develop image reports 503 after any migration beyond V1.17.
# Only that image may use the old route check. The candidate must always pass full health.
old_route() {
    healthy "$1" "$active" && return 0
    [[ "$active" == blue &&
       "$(docker inspect -f '{{.Config.Image}}' running_back_dev_blue)" == running-back-dev:9f619e26e770f5659c549ccf7f62dacbded0fab5 &&
       "$(probe "$1" active-type)" == blue &&
       "$(probe "$1" healthy-check status)" == unavailable:503 ]]
}
active= next=blue port=$blue
if [[ -L "$link" ]]; then
    active=$(cat "$active_file")
    case "$active" in
        blue) old_port=$blue next=green port=$green ;;
        green) old_port=$green ;;
        *) exit 1 ;;
    esac
    grep -Fq "proxy_pass http://127.0.0.1:$old_port;" "$NGINX_CONF"
    if grep -Fq "proxy_pass http://127.0.0.1:$port;" "$NGINX_CONF"; then exit 1; fi
    old_route public && old_route "$old_port" || exit 1
else
    [[ ! -e "$link" && ! -e "$active_file" ]]
fi
next_container="running_back_dev_$next"
docker build --build-arg JAR_FILE=app.jar -t "$image" "$stage"
docker rm -f "$next_container" >/dev/null 2>&1 || true
docker run -d --restart unless-stopped --name "$next_container" \
    --network "$network" -p "127.0.0.1:$port:8080" --memory 768m --cpus 1 \
    --log-opt max-size=10m --log-opt max-file=3 "${config_args[@]}" \
    -e SERVER_NAME=running-backend-develop -e SERVER_TYPE="$next" -e SPRING_PROFILES_ACTIVE=develop \
    --mount "type=bind,source=$APP_DIR/google,target=/run/runtaeho-google,readonly" \
    --mount "type=bind,source=$APP_DIR/apple,target=/run/runtaeho-apple,readonly" \
    -v "$APP_DIR/worker:/run/runtaeho:ro" "$image"
# A cold start on the single-CPU develop host can exceed 80 seconds.
for _ in {1..75}; do
    if healthy "$port" "$next"; then break; fi
    sleep 2
done
if ! healthy "$port" "$next"; then
    docker rm -f "$next_container"
    exit 1
fi
cp -p "$NGINX_CONF" "$stage/previous"
# Keep file permissions and replace the site without modifying its symlink.
cp -p "$NGINX_CONF" "$NGINX_CONF.next"
sed -E "s#proxy_pass http://127\.0\.0\.1:(12652|12654);#proxy_pass http://127.0.0.1:$port;#" "$stage/previous" > "$NGINX_CONF.next"
grep -Fq "proxy_pass http://127.0.0.1:$port;" "$NGINX_CONF.next"
mark paused
mv "$NGINX_CONF.next" "$NGINX_CONF"
if [[ -z "$active" ]]; then ln -s "$NGINX_CONF" "$link"; fi
rollback() {
    cp -p "$stage/previous" "$NGINX_CONF"
    if [[ -z "$active" ]]; then unlink "$link"; fi
    if [[ "$1" == reload ]]; then
        if ! nginx -t || ! systemctl reload nginx; then
            if [[ -z "$active" ]] || ! old_route public; then
                echo 'Uncertain routing. Both containers retained, workers paused.' >&2
                exit 1
            fi
        fi
    fi
    if [[ -n "$active" ]]; then
        old_route public || exit 1
        mark "$active"
    else
        unlink "$active_file"
    fi
    docker rm -f "$next_container"
    exit 1
}
nginx -t || rollback config
systemctl reload nginx || rollback reload
for _ in {1..12}; do
    if healthy public "$next"; then break; fi
    sleep 1
done
healthy public "$next" || rollback reload
if [[ -n "$active" ]]; then
    old="running_back_dev_$active"
    docker stop --time 120 "$old"
    status=$(docker inspect -f '{{.State.ExitCode}}' "$old")
    [[ "$status" == 0 || "$status" == 143 ]] || { echo 'Check worker shutdown before resuming' >&2; exit 1; }
fi
mark "$next"
mv "$stage/app.jar" app.jar
echo "develop $next $1"
