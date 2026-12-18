#!/usr/bin/env bash
# Deploys the new KilaKitu onto this server, in place.
#
#   sudo bash deploy.sh                 # dry run: says what it would do
#   sudo bash deploy.sh --apply         # does it
#
# Expects, next to this script:
#   deploy.env                  settings for THIS server (see deploy.env.example)
#   release/kilakitu-engine.jar release/web/  release/admin/   (from build-release.sh)
#
# What it does, in order, stopping at the first problem:
#   1. checks the release, the settings and the env file
#   2. full backup (backup-live.sh)
#   3. copies product photos out of the web root into UPLOADS (they stop being
#      deletable by a website deploy from here on)
#   4. puts the new storefront and admin in place (a new folder + a switch of
#      one link, so rollback is instant)
#   5. installs the engine jar and its service, starts it - Flyway upgrades the
#      database on start, Hibernate refuses to start on any mismatch
#   6. installs the nginx config, tests it, reloads
#   7. checks health, the shop, the admin and a product photo
# Roll back with:  sudo bash rollback.sh
set -uo pipefail
cd "$(dirname "$0")"
APPLY=false; [ "${1:-}" = "--apply" ] && APPLY=true
TS=$(date +%Y%m%d-%H%M%S)
step(){ printf '\n\033[1m== %s\033[0m\n' "$*"; }
ok(){ printf '   \033[32mok\033[0m %s\n' "$*"; }
die(){ printf '\n\033[31mSTOPPED: %s\033[0m\n' "$*"; exit 1; }
run(){ if $APPLY; then eval "$@" || die "command failed: $*"; else echo "   would: $*"; fi }

[ "$(id -u)" = 0 ] || die "run with sudo"
[ -f deploy.env ] || die "deploy.env not found (copy deploy.env.example and fill it in)"
# shellcheck disable=SC1091
. ./deploy.env
for v in DOMAIN_WEB APP_DIR WEB_ROOT ADMIN_ROOT UPLOADS ENV_FILE SERVICE RUN_USER DB_NAME; do
  [ -n "${!v:-}" ] || die "$v is not set in deploy.env"
done

step "1. Checking the release and settings"
[ -f release/kilakitu-engine.jar ] || die "release/kilakitu-engine.jar missing"
[ -f release/web/index.html ] || die "release/web/index.html missing"
[ -f release/admin/index.html ] || die "release/admin/index.html missing"
[ -f "$ENV_FILE" ] || die "$ENV_FILE missing - create it from kilakitu-engine.env.example"
[ "$(stat -c %a "$ENV_FILE")" = 600 ] || die "$ENV_FILE must be chmod 600 (it holds secrets)"
grep -qE '^HIBERNATE_DDL_AUTO=validate' "$ENV_FILE" || die "set HIBERNATE_DDL_AUTO=validate in $ENV_FILE"
grep -qE '^UPLOAD_PATH='"$UPLOADS"'$' "$ENV_FILE" || die "set UPLOAD_PATH=$UPLOADS in $ENV_FILE"
command -v java >/dev/null || die "java not installed"
java -version 2>&1 | grep -qE '"(17|21)' || die "Java 17 or newer is required for the new engine"
if [ -f ../check-env.sh ]; then
  bash ../check-env.sh "$ENV_FILE" || die "engine settings check failed - fix the FAIL lines before deploying"
fi
ok "release, settings and Java look right"

step "2. Full backup first"
if $APPLY; then bash ./backup-live.sh || die "backup failed - nothing changed"; else echo "   would: bash ./backup-live.sh"; fi

step "3. Moving product photos out of the web root"
# The service user owns the photos, so it has to exist before they are copied.
# It used to be created in step 5, after this step had already tried to give
# it the photos - and on a server where it did not exist yet, the deploy
# stopped here.
run "id -u '$RUN_USER' >/dev/null 2>&1 || useradd --system --home '$APP_DIR' --shell /usr/sbin/nologin '$RUN_USER'"
run "mkdir -p '$UPLOADS'"
# "Copy unless already there". Newer coreutils (Ubuntu 25.04 has 9.5) print a
# warning for every file with -n - 1,482 lines of noise hiding real errors.
if cp --help 2>&1 | grep -q 'update=none'; then CP_KEEP="--update=none"; else CP_KEEP="-n"; fi
# ID documents and payslips for Lipa Mdogo Mdogo. Must not sit under $UPLOADS,
# which nginx serves to anyone.
PRIVATE_DIR=$(grep -E '^PRIVATE_UPLOAD_PATH=' "$ENV_FILE" | tail -1 | cut -d= -f2-)
case "$PRIVATE_DIR" in
  "") die "set PRIVATE_UPLOAD_PATH in $ENV_FILE (e.g. /var/lib/kilakitu/private-uploads)";;
  "${UPLOADS%/}"/*) die "PRIVATE_UPLOAD_PATH ($PRIVATE_DIR) is inside UPLOAD_PATH, which nginx serves publicly - move it outside";;
esac
# EVERY image, not only the 1763570571401_NAME.png shape. The survey found no
# files of that shape at all, so the earlier filter copied nothing and would
# have left all 1,482 product photos unreachable after the switch.
PHOTO_SRC="${OLD_PHOTO_DIR:-${OLD_WEB_ROOT:-}}"
if [ -n "$PHOTO_SRC" ] && [ -d "$PHOTO_SRC" ]; then
  COUNT=$(find "$PHOTO_SRC" -maxdepth 1 -type f -regextype posix-extended \
          -iregex '.*\.(jpe?g|png|gif|svg|webp|avif|jfif|bmp|ico|pdf)' | wc -l)
  echo "   $COUNT product photos found in $PHOTO_SRC"
  # Both the copy below and the nginx rule work on the top level only. A photo
  # sitting in a subfolder is copied by neither and 404s after the switch, with
  # nothing anywhere saying so - which is the worst way to lose an image.
  NESTED=$(find "$PHOTO_SRC" -mindepth 2 -type f -regextype posix-extended \
           -iregex '.*\.(jpe?g|png|gif|svg|webp|avif|jfif|bmp|ico|pdf)' | wc -l)
  if [ "$NESTED" -gt 0 ]; then
    echo "   WARNING: $NESTED image(s) sit in SUBFOLDERS of $PHOTO_SRC."
    echo "   Those are not copied and will not be served. Check them before going live:"
    find "$PHOTO_SRC" -mindepth 2 -type f -regextype posix-extended \
         -iregex '.*\.(jpe?g|png|gif|svg|webp|avif|jfif|bmp|ico|pdf)' | head -5 | sed 's/^/     /'
  fi
  if [ "$COUNT" -eq 0 ]; then
    die "No photos found in $PHOTO_SRC. Deploying now would leave every product
     image broken. Check OLD_PHOTO_DIR against the survey before continuing."
  fi
  run "find '$PHOTO_SRC' -maxdepth 1 -type f -regextype posix-extended \
       -iregex '.*\.(jpe?g|png|gif|svg|webp|avif|jfif|bmp|ico|pdf)' -exec cp $CP_KEEP {} '$UPLOADS/' \\;"
  run "chown -R '$RUN_USER':'$RUN_USER' '$UPLOADS'"
  # Copied, never moved: the old directory stays exactly as it is so rollback
  # has something to roll back to.
  ok "photos copied (originals left where they are)"
else
  die "OLD_PHOTO_DIR is not set or does not exist. Photos would not be copied
     and every product image would break. Check the survey."
fi

step "4. New storefront and admin"
for pair in "$WEB_ROOT:release/web" "$ADMIN_ROOT:release/admin"; do
  root=${pair%%:*}; src=${pair##*:}
  run "mkdir -p '$root/releases/$TS'"
  run "cp -R '$src/.' '$root/releases/$TS/'"
  run "ln -sfn '$root/releases/$TS' '$root/current.new' && mv -Tf '$root/current.new' '$root/current'"
  ok "$root/current -> releases/$TS"
done

step "5. Engine"
run "id -u '$RUN_USER' >/dev/null 2>&1 || useradd --system --home '$APP_DIR' --shell /usr/sbin/nologin '$RUN_USER'"
run "mkdir -p '$PRIVATE_DIR' && chown '$RUN_USER' '$PRIVATE_DIR' && chmod 700 '$PRIVATE_DIR'"
run "mkdir -p '$APP_DIR'"
# Only a jar from a deploy that FINISHED counts as "previous". A failed attempt
# leaves its jar behind, and saving that as the rollback target meant rollback
# went back to the half-finished build instead of the site that was working.
if [ -f "$APP_DIR/.deployed-ok" ] && [ -f "$APP_DIR/kilakitu-engine.jar" ]; then
  run "cp -p '$APP_DIR/kilakitu-engine.jar' '$APP_DIR/kilakitu-engine.previous.jar'"
  # This attempt has not finished yet; if it fails and is re-run, its jar must
  # not be mistaken for a working one and copied over previous.jar.
  run "rm -f '$APP_DIR/.deployed-ok'"
  # Past the first deploy: rollback means "the previous new release" now, not
  # the old hand-started site.
  run "rm -f '$APP_DIR/.old-engine'"
fi
if [ -n "${OLD_ENGINE_STOP:-}" ]; then
  run "systemctl stop '$OLD_ENGINE_STOP'"
fi
# The live engine is a bare `java -jar` (no service), still holding port 8085.
# It used to be left for you to stop "in another window" while this script
# carried on, so the new engine raced it for the port. Now it is stopped here,
# and the script waits until the port is actually free.
if [ -n "${OLD_ENGINE_PATTERN:-}" ]; then
  if pgrep -f "$OLD_ENGINE_PATTERN" >/dev/null; then
    if $APPLY; then
      # Remember how it was started, so rollback.sh can start it again.
      OLD_PID=$(pgrep -f "$OLD_ENGINE_PATTERN" | head -1)
      { echo "OLD_ENGINE_CWD=$(readlink /proc/$OLD_PID/cwd)"
        echo "OLD_ENGINE_CMD=\"$(tr '\0' ' ' < /proc/$OLD_PID/cmdline | sed 's/ *$//')\""
      } > "$APP_DIR/.old-engine"
    fi
    run "pkill -f '$OLD_ENGINE_PATTERN'"
    if $APPLY; then
      for i in $(seq 1 30); do
        ss -ltn 2>/dev/null | grep -q ':8085 ' || break
        sleep 1
        [ "$i" = 30 ] && run "pkill -9 -f '$OLD_ENGINE_PATTERN'" && sleep 2
      done
      ss -ltn 2>/dev/null | grep -q ':8085 ' && die "port 8085 is still taken after stopping the old engine - see: ss -ltnp | grep 8085"
      ok "old engine stopped, port 8085 free"
    fi
  else
    echo "   old engine ($OLD_ENGINE_PATTERN) is not running"
  fi
fi
run "cp release/kilakitu-engine.jar '$APP_DIR/kilakitu-engine.jar'"
run "chown -R '$RUN_USER':'$RUN_USER' '$APP_DIR'"
# Render the unit from deploy.env rather than copying it verbatim. The unit
# once named /etc/kilakitu/kilakitu-engine.env while make-engine-env.sh wrote
# /etc/kilakitu/engine.env, so systemd would have started java with no
# environment and the engine would have died on an unresolved ${DB_URL} - at
# the one moment the old engine was already stopped.
sed -e "s|__APP_DIR__|$APP_DIR|g" \
    -e "s|__RUN_USER__|$RUN_USER|g" \
    -e "s|__ENV_FILE__|$ENV_FILE|g" \
    kilakitu-engine.service > /tmp/$SERVICE.service
if grep -q '__' /tmp/$SERVICE.service; then
  die "The service template still has unsubstituted placeholders: $(grep '__' /tmp/$SERVICE.service | tr '\n' ' ')"
fi
[ -f "$ENV_FILE" ] || die "$ENV_FILE does not exist. Run make-engine-env.sh first - systemd would otherwise start the engine with no database password and it would not come up."
run "cp /tmp/$SERVICE.service /etc/systemd/system/'$SERVICE'.service"
run "systemctl daemon-reload && systemctl enable '$SERVICE' && systemctl restart '$SERVICE'"
if $APPLY; then
  echo -n "   waiting for the engine to start and upgrade the database"
  for i in $(seq 1 60); do
    sleep 3; echo -n "."
    curl -fs http://127.0.0.1:8085/actuator/health >/dev/null 2>&1 && { echo; ok "engine healthy"; break; }
    [ "$i" = 60 ] && { echo; journalctl -u "$SERVICE" -n 40 --no-pager; die "engine did not start - see the log above; run rollback.sh"; }
  done
fi

step "6. nginx"
# The old sites are files in /etc/nginx/conf.d. Left in place, they and the new
# file both claim kilakitu.co.ke, nginx keeps the first one it read - the old
# one - and the new site never goes live. They are moved aside, not deleted;
# rollback.sh moves them back.
OLD_CONF_DIR=/etc/nginx/kilakitu-old-conf
for f in ${OLD_NGINX_CONFS:-}; do
  if [ -f "$f" ]; then
    run "mkdir -p '$OLD_CONF_DIR' && mv '$f' '$OLD_CONF_DIR/'"
  fi
done
run "cp nginx-kilakitu.conf /etc/nginx/sites-available/kilakitu"
run "ln -sfn /etc/nginx/sites-available/kilakitu /etc/nginx/sites-enabled/kilakitu"
if $APPLY; then
  if ! nginx -t; then
    rm -f /etc/nginx/sites-enabled/kilakitu
    [ -d "$OLD_CONF_DIR" ] && mv "$OLD_CONF_DIR"/*.conf /etc/nginx/conf.d/ 2>/dev/null
    die "the new nginx config failed its test; the old sites were put back. Run rollback.sh for the engine."
  fi
  if nginx -t 2>&1 | grep -q 'conflicting server name'; then
    echo "   WARNING: nginx reports a conflicting server name - another site file still claims a KilaKitu domain"
  fi
else
  echo "   would: nginx -t"
fi
run "systemctl reload nginx"
ok "nginx reloaded"

step "7. Checking the live site"
if $APPLY; then
  fail=0
  check(){ printf '   %-42s' "$1"; if eval "$2" >/dev/null 2>&1; then printf '\033[32mok\033[0m\n'; else printf '\033[31mFAILED\033[0m\n'; fail=1; fi }
  check "API health" "curl -fs https://$DOMAIN_WEB/health"
  check "shop home page" "curl -fs https://$DOMAIN_WEB/ | grep -q '<app-root'"
  check "products from the API" "curl -fs 'https://$DOMAIN_WEB/api/kilakitu/v1/product/findAllApproved?page=0&size=1' | grep -q '\"id\"'"
  check "admin sign-in page" "curl -fs https://$DOMAIN_ADMIN/ | grep -q '<app-root'"
  PHOTO=$(curl -fs "https://$DOMAIN_WEB/api/kilakitu/v1/product/findAllApproved?page=0&size=1" | sed -E 's/.*"coverimage":"([^"]+)".*/\1/')
  check "a product photo loads" "curl -fsI 'https://$DOMAIN_WEB/api/kilakitu/v1/media/$PHOTO' | grep -qi 'content-type: image'"
  check "old photo link still works" "curl -fsI 'https://$DOMAIN_WEB/$PHOTO' | grep -qi 'content-type: image'"
  [ $fail = 0 ] || die "some checks failed - consider: sudo bash rollback.sh"
  # Remember what is known to work, for rollback.sh.
  date -Is > "$APP_DIR/.deployed-ok"
  for root in "$WEB_ROOT" "$ADMIN_ROOT"; do
    [ -L "$root/good" ] && ln -sfn "$(readlink "$root/good")" "$root/previous-good"
    ln -sfn "$root/releases/$TS" "$root/good"
  done
  printf '\n\033[32mDeployed.\033[0m Storefront release %s. Roll back with: sudo bash rollback.sh\n' "$TS"
  echo "Next: one small real M-Pesa payment on the live site, then check it in the admin."
else
  printf '\n(dry run - nothing changed). Re-run with --apply when ready.\n'
fi
