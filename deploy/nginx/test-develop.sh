#!/bin/sh
# Run in a disposable nginx:alpine container with --network none and this directory mounted read-only at /fixtures.
set -eu
[ -f /fixtures/runtaeho-develop.conf.example ] || exit 2
cd /tmp
mkdir -p sites-enabled sites-available /etc/nginx/snippets
cp /fixtures/runtaeho-develop-access.conf.example /etc/nginx/snippets/runtaeho-develop-access.conf
render() {
    sed -E -e '/^[[:space:]]*(ssl_|include .*letsencrypt|listen \[::\])/d' \
        -e 's/ ssl;/;/' -e "s/__GARMIN_WEBHOOK_TOKEN__/$2/g" \
        "/fixtures/$1.conf.example" > "sites-available/$1"
}
render dev-runtaeho prodtest
render runtaeho-develop unused
ln -s /tmp/sites-available/dev-runtaeho sites-enabled/dev-runtaeho
ln -s /tmp/sites-available/runtaeho-develop sites-enabled/default
cat > test.conf <<'EOF'
pid /tmp/nginx.pid;
events {}
http {
    include /tmp/sites-enabled/*;
    server { listen 127.0.0.1:12642; return 200 "prod:$arg_token"; }
    server {
        listen 127.0.0.1:12652;
        add_header Set-Cookie test;
        return 200 "blue:$arg_token:$http_cookie";
    }
    server { listen 127.0.0.1:12654; return 200 "green:$arg_token:$http_cookie"; }
}
EOF
nginx -t -c /tmp/test.conf
nginx -c /tmp/test.conf
trap 'nginx -c /tmp/test.conf -s quit' EXIT
prod=http://127.0.0.1:12643
dev=http://127.0.0.1:12653
webhook=/api/v1/garmin/webhook
check_routes() {
    [ "$(curl -fsS "$prod/healthy-check")" = prod: ]
    [ "$(curl -fsS -XPOST "http://127.0.0.1:443$webhook/prodtest")" = prod:prodtest ]
    [ "$(curl -fsS -b secret=value "$dev/api/v1/users/me")" = "$1::" ]
    [ "$(curl -fsS -b secret=value "$dev/api/v1/garmin/connection")" = "$1::" ]
    [ "$(curl -s -o /dev/null -w '%{http_code}' "$dev/api/v1/garmin/callback")" = 404 ]
    [ "$(curl -s -o /dev/null -w '%{http_code}' -XDELETE "$dev/api/v1/garmin/connection")" = 403 ]
    if curl -fsSi "$dev/healthy-check" | grep -qi Set-Cookie; then exit 1; fi
    for url in "$dev/admin" "$dev/mcp" "$dev/api/v1/admin" "$dev/api/v1/garmin/authorization" "$dev$webhook/devtest" "$dev$webhook/prodtest" "$prod$webhook/devtest"; do
        [ "$(curl -s -o /dev/null -w '%{http_code}' -XPOST "$url")" = 404 ]
    done
}
check_routes blue
sed -i 's/12652;/12654;/g' sites-available/runtaeho-develop
nginx -c /tmp/test.conf -s reload
sleep 1
check_routes green
echo 'Nginx split routing passed'
