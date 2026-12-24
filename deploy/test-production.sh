#!/usr/bin/env bash
# Exercise both colors and a failed candidate without touching the host.
set -euo pipefail
cd "$(dirname "$0")"
root=$(mktemp -d)
trap 'rm -rf "$root"' EXIT
mkdir "$root/bin" "$root/app"
export root PATH="$root/bin:$PATH"
touch "$root/app/.env" "$root/app/Dockerfile" "$root/app/app.jar"
echo 'proxy_pass http://127.0.0.1:12644;' > "$root/site"
echo green > "$root/live"
sed -e "s|/home/taeho/app|$root/app|g" -e "s|/etc/nginx/sites-available/dev-runtaeho|$root/site|" \
    blue-green-deploy.sh > "$root/switch"
cat > "$root/bin/tool" <<'EOF'
#!/usr/bin/env bash
set -eu
case "$(basename "$0")" in
    docker)
        case "$1" in
            build) [[ "$*" == *'JAR_FILE=app.jar '* ]] ;;
            run) [[ "$*" == *'SPRING_PROFILES_ACTIVE=production '* && "$*" != *running_back_dev* ]] ;;
        esac ;;
    curl)
        case "$*" in
            *:12643/active-type) cat "$root/live" ;;
            *:12642/active-type) echo blue ;;
            *:12644/active-type) echo green ;;
            */healthy-check) [[ ${UNHEALTHY:-0} == 0 ]] && echo running-backend || exit 1 ;;
            *) exit 1 ;;
        esac ;;
    sudo)
        case "$1" in
            sed)
                [[ "$5" == "$root/site" ]]
                sed -E "$4" "$root/site" > "$root/new"
                mv "$root/new" "$root/site" ;;
            nginx) [[ ${INVALID:-0} == 0 ]] ;;
            systemctl)
                if grep -q ':12642;' "$root/site"; then echo blue; else echo green; fi > "$root/live" ;;
            *) exit 1 ;;
        esac ;;
    sleep) ;;
esac
EOF
chmod +x "$root/bin/tool"
for tool in docker curl sudo sleep; do ln -s tool "$root/bin/$tool"; done
deploy() { bash "$root/switch" 1111111111111111111111111111111111111111; }
if UNHEALTHY=1 deploy; then exit 1; fi
if INVALID=1 deploy; then exit 1; fi
[[ $(cat "$root/live") == green ]] && grep -q ':12644;' "$root/site" || exit 1
deploy
[[ $(cat "$root/live") == blue ]]
deploy
[[ $(cat "$root/live") == green ]]
echo "production deployment checks passed"
