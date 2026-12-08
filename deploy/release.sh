#!/usr/bin/env bash
set -euo pipefail
umask 077
IFS= read -r admin
# Feed sudo through stdin only. Keep the password out of argv, files and Docker.
sudo() { command sudo -k -S -p '' "$@" <<<"$admin"; }
stage=$PWD
app=/home/taeho/app
jar=running-1.0.0.jar
conf=/etc/nginx/sites-available/dev-runtaeho
exec 9>"$app/.deploy.lock"
flock -n 9
echo "$2  $jar" | sha256sum -c -
sudo nginx -t
local_url=https://127.0.0.1:12643/active-type
old=$(curl -kfsS --max-time 10 "$local_url")
case "$old" in
    blue) next=green; port=12642; other=12644 ;;
    green) next=blue; port=12644; other=12642 ;;
    *) exit 1 ;;
esac
grep -Fq "proxy_pass http://127.0.0.1:$port;" "$conf"
if grep -Fq "proxy_pass http://127.0.0.1:$other;" "$conf"; then exit 1; fi
mkdir previous image
docker inspect --format '{{.Config.Image}} {{.Image}}' "running_back_$old" > previous/image
docker cp "running_back_$old:/app/app.jar" "previous/$jar"
cp "$conf" "$app/Dockerfile" previous/
echo "Rollback files on server: $stage/previous"
python3 carry_credentials.py "previous/$jar" "$jar"
mv "$jar" image/
cp Dockerfile image/
expected=$(sha256sum "image/$jar" | cut -d' ' -f1)
BUILD_DIR="$stage/image"
VERIFY_SHA=$expected
# Source in a subshell so the sudo function is available without exporting secrets.
( source ./blue-green-deploy.sh "$1" )
[[ $(curl -kfsS --max-time 10 "$local_url") == "$next" ]]
cp "image/$jar" "$app/$jar.new"
mv "$app/$jar.new" "$app/$jar"
cp Dockerfile "$app/Dockerfile"
printf '%s\n' "$next" > active
echo "Active $next, JAR SHA-256 $expected"
