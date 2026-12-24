#!/usr/bin/env bash
set -euo pipefail

APP_DIR="/home/taeho/app"
NGINX_CONF="/etc/nginx/sites-available/dev-runtaeho"

BLUE_PORT="12642"
GREEN_PORT="12644"
VERSION="${1:-}"

if [[ ! "$VERSION" =~ ^[0-9a-f]{40}$ ]]; then
    echo "Usage: $0 <commit-sha>" >&2
    exit 2
fi

if [[ ! -f "$APP_DIR/.env" || ! -f "$APP_DIR/Dockerfile" || ! -f "$APP_DIR/app.jar" ]]; then
    echo "Missing /home/taeho/app/.env, Dockerfile, or app.jar" >&2
    exit 1
fi

if [[ ! -f "$NGINX_CONF" ]]; then
    echo "Missing $NGINX_CONF" >&2
    exit 1
fi

if grep -Fq "proxy_pass http://127.0.0.1:${GREEN_PORT};" "$NGINX_CONF"; then
    if grep -Fq "proxy_pass http://127.0.0.1:${BLUE_PORT};" "$NGINX_CONF"; then
        echo "Both upstream ports are configured. Check $NGINX_CONF before deploying." >&2
        exit 1
    fi
    active_color="green"
    active_port="$GREEN_PORT"
    next_color="blue"
    next_port="$BLUE_PORT"
elif grep -Fq "proxy_pass http://127.0.0.1:${BLUE_PORT};" "$NGINX_CONF"; then
    active_color="blue"
    active_port="$BLUE_PORT"
    next_color="green"
    next_port="$GREEN_PORT"
else
    echo "Expected proxy_pass for port $BLUE_PORT or $GREEN_PORT in $NGINX_CONF" >&2
    exit 1
fi

active_container="running_back_${active_color}"
next_container="running_back_${next_color}"
image="running-back:${VERSION}"

require_active() {
    local actual
    if ! actual=$(curl -k -fsS --max-time 10 https://127.0.0.1:12643/active-type) || [[ "$actual" != "$1" ]]; then
        echo "Cannot confirm active upstream $1. Keeping both containers." >&2
        exit 1
    fi
}

set_upstream() {
    sudo sed -i -E "s#proxy_pass http://127\\.0\\.0\\.1:(${BLUE_PORT}|${GREEN_PORT});#proxy_pass http://127.0.0.1:$1;#" "$NGINX_CONF"
}

echo "[1/6] Build image: $image"
docker build --build-arg JAR_FILE=app.jar -t "$image" "$APP_DIR"

echo "[2/6] Start $next_color container"
require_active "$active_color"
docker rm -f "$next_container" >/dev/null 2>&1 || true
docker run -d \
    --name "$next_container" \
    --restart unless-stopped \
    --network running-dev \
    --env-file "$APP_DIR/.env" \
    -e SPRING_PROFILES_ACTIVE=production \
    -e "SERVER_TYPE=$next_color" \
    -e "SERVER_PORT=8080" \
    -p "127.0.0.1:${next_port}:8080" \
    "$image" >/dev/null

echo "[3/6] Check $next_color health"
for _ in $(seq 1 30); do
    if curl -fsS "http://127.0.0.1:${next_port}/healthy-check" >/dev/null \
        && [[ "$(curl -fsS "http://127.0.0.1:${next_port}/active-type")" == "$next_color" ]]; then
        health_ok="true"
        break
    fi
    sleep 2
done

if [[ "${health_ok:-false}" != "true" ]]; then
    echo "$next_color health check failed. Keeping $active_color active." >&2
    docker logs "$next_container" --tail 200 >&2 || true
    require_active "$active_color"
    docker rm -f "$next_container" >/dev/null 2>&1 || true
    exit 1
fi

echo "[4/6] Switch Nginx to $next_color"
set_upstream "$next_port"
if ! sudo nginx -t; then
    echo "Nginx config check failed. Rolling back proxy_pass." >&2
    set_upstream "$active_port"
    require_active "$active_color"
    docker rm -f "$next_container" >/dev/null 2>&1 || true
    exit 1
fi
if ! sudo systemctl reload nginx; then
    set_upstream "$active_port"
    echo "Nginx reload failed. Restored proxy_pass. Check the live upstream before retrying." >&2
    exit 1
fi

echo "[5/6] Verify Nginx"
for _ in $(seq 1 15); do
    if [[ "$(curl -k -fsS https://127.0.0.1:12643/active-type)" == "$next_color" ]]; then
        nginx_ok="true"
        break
    fi
    sleep 1
done

if [[ "${nginx_ok:-false}" != "true" ]]; then
    echo "Nginx verification failed. Rolling back to $active_color." >&2
    set_upstream "$active_port"
    sudo nginx -t
    sudo systemctl reload nginx
    require_active "$active_color"
    docker rm -f "$next_container" >/dev/null 2>&1 || true
    exit 1
fi

echo "[6/6] Stop $active_color container after drain"
sleep 30
require_active "$next_color"
docker stop --time 40 "$active_container" >/dev/null 2>&1 || true
docker rm "$active_container" >/dev/null 2>&1 || true
docker stop --time 40 running_back >/dev/null 2>&1 || true
docker rm running_back >/dev/null 2>&1 || true

echo "Deployment complete. Active color: $next_color"
