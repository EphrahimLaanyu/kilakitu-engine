#!/usr/bin/env bash
# Puts the previous KilaKitu back: previous website, previous admin, previous
# engine jar. Takes seconds. Does NOT restore the database - schema changes are
# additive, so the old engine runs against the upgraded database; restore a dump
# only if data is wrong, and say so before doing it (orders placed since the
# deploy would be lost).
#
#   sudo bash rollback.sh
set -uo pipefail
cd "$(dirname "$0")"
. ./deploy.env
die(){ printf '\033[31m%s\033[0m\n' "$*"; exit 1; }
[ "$(id -u)" = 0 ] || die "run with sudo"

# The first deploy has not been confirmed as working while .old-engine is
# there: going back means going back to the old site. After that, it means
# the previous release that finished deploying.
FIRST=false; [ -f "$APP_DIR/.old-engine" ] && FIRST=true

if ! $FIRST; then
  for root in "$WEB_ROOT" "$ADMIN_ROOT"; do
    if [ -L "$root/previous-good" ]; then prev=$(readlink "$root/previous-good")
    else prev=$(ls -1dt "$root"/releases/*/ 2>/dev/null | sed -n 2p); prev=${prev%/}; fi
    [ -n "$prev" ] || { echo "no previous release under $root - leaving it"; continue; }
    ln -sfn "$prev" "$root/current.new" && mv -Tf "$root/current.new" "$root/current"
    echo "rolled back $root -> $prev"
  done
fi

OLD_CONF_DIR=/etc/nginx/kilakitu-old-conf
if ! $FIRST && [ -f "$APP_DIR/kilakitu-engine.previous.jar" ]; then
  cp -p "$APP_DIR/kilakitu-engine.previous.jar" "$APP_DIR/kilakitu-engine.jar"
  systemctl restart "$SERVICE"
  echo "engine rolled back and restarted"
elif $FIRST; then
  # FIRST DEPLOY: there is no previous new-style release. Put the old site
  # back exactly as it ran before: its nginx files, and its hand-started engine.
  . "$APP_DIR/.old-engine"
  systemctl stop "$SERVICE" 2>/dev/null; systemctl disable "$SERVICE" 2>/dev/null
  rm -f /etc/nginx/sites-enabled/kilakitu
  if ls "$OLD_CONF_DIR"/*.conf >/dev/null 2>&1; then
    mv "$OLD_CONF_DIR"/*.conf /etc/nginx/conf.d/ && echo "old nginx sites restored"
  fi
  rmdir "$OLD_CONF_DIR" 2>/dev/null
  for i in $(seq 1 20); do ss -ltn | grep -q ':8085 ' || break; sleep 1; done
  # setsid + every stream redirected: otherwise the old engine stays attached to
  # this SSH session and the session cannot close while it runs.
  ( cd "$OLD_ENGINE_CWD" && setsid -f nohup $OLD_ENGINE_CMD < /dev/null >> "$OLD_ENGINE_CWD/old-engine-restart.log" 2>&1 )
  echo "old engine started again from $OLD_ENGINE_CWD: $OLD_ENGINE_CMD"
  echo -n "waiting for it"
  for i in $(seq 1 40); do sleep 3; echo -n "."; ss -ltn | grep -q ':8085 ' && break; done; echo
  rm -f "$APP_DIR/.old-engine" "$APP_DIR/.deployed-ok"
else
  echo "no previous engine jar kept - if the old API ran another way, start it again now"
fi
nginx -t && systemctl reload nginx 2>/dev/null || echo "nginx config test FAILED - check: nginx -t"
# The engine takes 15-60 seconds to start; do not call it broken after five.
echo -n "checking the site"
for i in $(seq 1 30); do
  curl -fs "https://$DOMAIN_WEB/api/kilakitu/v1/product/findAllApproved?page=0&size=1" >/dev/null 2>&1 && break
  sleep 3; echo -n "."
done; echo
curl -fs "https://$DOMAIN_WEB/" >/dev/null && echo "shop page answering" || echo "shop page NOT answering - check: nginx -t"
curl -fs "https://$DOMAIN_WEB/api/kilakitu/v1/product/findAllApproved?page=0&size=1" >/dev/null && echo "products API answering" \
  || echo "products API NOT answering - check: journalctl -u $SERVICE -n 50 (new engine) or $APP_DIR/old-engine-restart.log (old)"
