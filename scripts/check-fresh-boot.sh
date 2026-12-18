#!/usr/bin/env bash
# Proves a brand-new database comes up the way production will:
# Flyway runs V1, V2..., then Hibernate validates the schema against the code.
#
# Throwaway local database only; nothing touches production. M-Pesa values are
# dummies and nothing sends SMS, email or payments at startup.
#
# Run:  bash ~/Desktop/kilakitu-platform/kilakituengine/scripts/check-fresh-boot.sh
set -u
cd "$(dirname "$0")/.."
ENGINE_DIR="$(pwd)"
DB=kilakitu_freshcheck
PORT=8099
LOG="$ENGINE_DIR/freshboot-run.log"
TMP_UPLOADS="$(mktemp -d)"

say()  { printf '\n\033[1m%s\033[0m\n' "$*"; }
fail() { printf '\n\033[31mSTOPPED: %s\033[0m\n' "$*"; exit 1; }

# ---- Java 17 -------------------------------------------------------------
if [ -x /usr/libexec/java_home ] && /usr/libexec/java_home -v 17+ >/dev/null 2>&1; then
  export JAVA_HOME="$(/usr/libexec/java_home -v 17+)"
fi
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
JV=$("$JAVA_BIN" -version 2>&1 | awk -F'"' '/version/{print $2}')
JMAJOR=${JV%%.*}
[ -n "$JMAJOR" ] && [ "$JMAJOR" -ge 17 ] 2>/dev/null \
  || fail "Java 17 or newer is needed (found: ${JV:-none}). Install it with:  brew install openjdk@17"
say "Java $JV ✓"

# ---- Postgres tools ------------------------------------------------------
for d in /opt/homebrew/opt/postgresql@*/bin /usr/local/opt/postgresql@*/bin /Applications/Postgres.app/Contents/Versions/latest/bin; do
  [ -d "$d" ] && PATH="$d:$PATH"
done
command -v psql >/dev/null && command -v pg_dump >/dev/null \
  || fail "psql/pg_dump not found. Is PostgreSQL installed? (brew install postgresql@16)"

read -r -p "Local Postgres user [postgres]: " PGUSER; PGUSER=${PGUSER:-postgres}
read -r -s -p "Password for $PGUSER (Enter if none): " PGPASSWORD; echo
export PGUSER PGPASSWORD PGHOST=localhost PGPORT=5432

psql -d postgres -Atc 'select 1' >/dev/null 2>&1 \
  || fail "Could not sign in to Postgres on localhost:5432 as $PGUSER. Check it is running and the password."
say "Postgres ✓"

psql -d postgres -qc "DROP DATABASE IF EXISTS $DB" >/dev/null && \
psql -d postgres -qc "CREATE DATABASE $DB" >/dev/null || fail "Could not create $DB"
say "Created empty database $DB ✓"

# ---- Start the engine ----------------------------------------------------
say "Starting the engine (first run downloads dependencies — can take a few minutes)…"
set -m
DB_URL="jdbc:postgresql://localhost:5432/$DB" DB_USERNAME="$PGUSER" DB_PASSWORD="$PGPASSWORD" \
SERVER_PORT=$PORT UPLOAD_PATH="$TMP_UPLOADS/pub" PRIVATE_UPLOAD_PATH="$TMP_UPLOADS/priv" \
JWT_SECRET="$(openssl rand -base64 64 | tr -d '\n')" \
MPESA_SHORTCODE=000000 MPESA_PASSKEY=dummy MPESA_CONSUMER_KEY=dummy MPESA_CONSUMER_SECRET=dummy \
sh ./mvnw -q clean spring-boot:run >"$LOG" 2>&1 &
ENGINE_PID=$!
cleanup() { kill -- -"$ENGINE_PID" 2>/dev/null; sleep 2; kill -9 -- -"$ENGINE_PID" 2>/dev/null; rm -rf "$TMP_UPLOADS"; }
trap cleanup EXIT

UP=""
for i in $(seq 1 120); do          # up to 10 minutes
  sleep 5
  if curl -fs "http://localhost:$PORT/actuator/health" >/dev/null 2>&1; then UP=1; break; fi
  kill -0 "$ENGINE_PID" 2>/dev/null || break
  [ $((i % 6)) -eq 0 ] && echo "  still starting… ($((i*5))s)"
done
[ -n "$UP" ] || { echo; tail -40 "$LOG"; fail "The engine did not start. The last lines are above; full log: $LOG — paste it to your developer."; }
say "Engine started: Flyway migrated and Hibernate validate passed ✓"

cleanup; trap - EXIT

# ---- Check what Flyway and the seeders did ----------------------------------
q() { psql -d "$DB" -Atc "$1"; }
echo "Flyway history:"; q "select '  V'||version||'  '||description||'  success='||success from flyway_schema_history order by installed_rank"
FAILED=$(q "select count(*) from flyway_schema_history where not success")
COLL=$(q "select count(*) from tbl_classification")
ZONES=$(q "select count(*) from tbl_delivery_zone")
echo "Collections seeded: $COLL   Delivery zones seeded: $ZONES"
psql -d postgres -qc "DROP DATABASE IF EXISTS $DB" >/dev/null
[ "$FAILED" = "0" ] && [ "$COLL" -ge 1 ] && [ "$ZONES" -ge 1 ] || fail "Something is off above — paste this output to your developer."
say "All good ✓  A fresh database boots with Flyway + validate."
