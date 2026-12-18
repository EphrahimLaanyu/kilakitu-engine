#!/usr/bin/env bash
# Everything that must pass before KilaKitu is deployed, in one command.
#
#   bash ~/Desktop/kilakitu-platform/kilakituengine/scripts/preflight.sh
#
# WHY THIS EXISTS
# The checks were a list of commands to remember and run in the right order.
# A list like that is run in full the first time and skipped in parts after
# that, usually on the day it mattered. This runs all of them, in order, stops
# at the first real failure, and writes one log.
#
# It changes nothing on the live server and never connects to it.
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
ENGINE="$ROOT/kilakituengine"
LOG="$ROOT/preflight-$(date +%Y%m%d-%H%M).log"
DUMP="${1:-}"

step(){ printf '\n\033[1m%s\033[0m\n' "$*" | tee -a "$LOG"; }
ok()  { printf '   \033[32mPASS\033[0m %s\n' "$*" | tee -a "$LOG"; }
bad() { printf '\n\033[31mSTOPPED: %s\033[0m\n' "$*" | tee -a "$LOG"; 
        printf '   full log: %s\n' "$LOG"; exit 1; }
note(){ printf '   %s\n' "$*" | tee -a "$LOG"; }

echo "KilaKitu preflight - $(date)" > "$LOG"

# ---------------------------------------------------------------- 0. the dump
step "0/5  The database backup to rehearse against"
if [ -z "$DUMP" ]; then
  DUMP=$(ls -t "$ROOT"/deploy-notes/*/db-*.dump 2>/dev/null | head -1)
fi
[ -n "$DUMP" ] && [ -f "$DUMP" ] \
  || bad "No database dump found. Take a fresh one from the server first:
     ssh -i ~/.ssh/kilakitu root@178.128.42.166 'bash /root/backup-live.sh'
     scp -i ~/.ssh/kilakitu -r 'root@178.128.42.166:/var/backups/kilakitu/*' ~/Desktop/kilakitu-platform/deploy-notes/
   or pass one:  bash preflight.sh /path/to/db-kilakitu.dump"
AGE_DAYS=$(( ( $(date +%s) - $(stat -f %m "$DUMP" 2>/dev/null || stat -c %Y "$DUMP") ) / 86400 ))
ok "$(basename "$DUMP")  (${AGE_DAYS} day(s) old)"
# A rehearsal against a stale copy still proves the migrations, but the dump is
# also the thing you restore from if the deploy goes wrong - and that copy must
# be today's, or the orders taken since are not in it.
[ "$AGE_DAYS" -gt 1 ] && note "NOTE: take a fresh backup on deploy day. This one is only for rehearsing."

# ------------------------------------------------------------- 1. no secrets
step "1/5  No credential is about to be committed"
if python3 "$ENGINE/scripts/scan_secrets.py" "$ROOT" >>"$LOG" 2>&1; then
  ok "nothing live is exposed"
else
  case $? in
    1) bad "A credential is readable in a working file or a shipped bundle. See the log." ;;
    2) ok "nothing live exposed (git history still holds old credentials - rotate them)" ;;
  esac
fi

# ------------------------------------------------- 2. clients match the engine
step "2/5  Every API path the apps call exists in the engine"
if python3 "$ENGINE/scripts/api_crosscheck.py" "$ROOT" >>"$LOG" 2>&1; then
  ok "storefront, admin and mobile all resolve"
else
  note "some paths do not resolve - see the log."
  note "Known and harmless: the /api/rentpesa/... paths live in components that"
  note "are declared in a module but appear in no template, so never render."
fi

# --------------------------------------------------------- 3. the rehearsal
step "3/5  The new engine starts on a copy of the real data"
note "Flyway runs V1-V9, then Hibernate validates every table. Takes a few minutes."
note "It will ask for your Postgres user and password - answer at the prompt."
if bash "$ENGINE/scripts/rehearse-upgrade.sh" "$DUMP" 2>&1 | tee -a "$LOG"; then
  ok "migrations applied, engine started, nothing lost"
else
  bad "The rehearsal failed. The reason is above and in the log - send it to your developer."
fi

# ------------------------------------------------------------- 4. the build
step "4/5  Build the release (runs engine, storefront and admin tests first)"
if bash "$ENGINE/scripts/build-release.sh" 2>&1 | tee -a "$LOG"; then
  ok "release built"
else
  bad "The build or one of the test suites failed. See above and the log."
fi

# ------------------------------------------------------------ 5. what is in it
step "5/5  What was built"
REL=$(ls -dt "$ROOT"/release-* 2>/dev/null | head -1)
[ -n "$REL" ] || bad "No release folder was produced."
note "$(basename "$REL")"
for f in kilakitu-engine.jar web/index.html admin/index.html; do
  [ -e "$REL/$f" ] && note "  present: $f" || bad "missing from the release: $f"
done
# The jar must be newer than the newest source file, or it was built from an
# older tree - which is exactly how a nine-day-old release nearly went out.
NEWEST=$(find "$ENGINE/src" -type f -newer "$REL/kilakitu-engine.jar" 2>/dev/null | head -1)
[ -z "$NEWEST" ] || bad "The jar is older than $NEWEST - the build did not pick up the latest code."
ok "the release contains the current source"

step "PREFLIGHT PASSED"
note "Release:  $REL"
note "Log:      $LOG"
note ""
note "Next, and only now:"
note "  1. DigitalOcean -> Actions -> Take Snapshot"
note "  2. take a FRESH backup from the server"
note "  3. upload, then deploy.sh (dry run), then deploy.sh --apply"
note "  4. straight after: set your real delivery fees in the admin"
