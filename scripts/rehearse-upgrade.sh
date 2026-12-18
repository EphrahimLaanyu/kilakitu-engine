#!/usr/bin/env bash
# REHEARSE the live upgrade on this Mac, using a copy of the live database.
#
#   bash scripts/rehearse-upgrade.sh ~/Downloads/db-kilakitu.dump
#
# Restores the backup into a throwaway local database, starts the NEW engine
# against it exactly as production will (Flyway baseline -> V2 upgrade -> V3
# indexes, then Hibernate validate), and proves no rows were lost. Nothing
# touches the live server. M-Pesa values are dummies; nothing sends SMS,
# email or payments at startup. The throwaway database is dropped at the end.
set -u
cd "$(dirname "$0")/.."
ENGINE_DIR="$(pwd)"
DUMP="${1:-}"
[ -f "$DUMP" ] || { echo "Usage: bash scripts/rehearse-upgrade.sh /path/to/db-kilakitu.dump"; exit 1; }
DUMP="$(cd "$(dirname "$DUMP")" && pwd)/$(basename "$DUMP")"
DB=kilakitu_rehearsal
PORT=8099
LOG="$ENGINE_DIR/rehearsal-run.log"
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

# The live server runs PostgreSQL 15. A rehearsal on a different major version
# tests a different SQL engine than the one we deploy to, so say so plainly
# rather than letting a false pass through.
LIVE_PG_MAJOR=15
LOCAL_PG_MAJOR=$(psql -d postgres -Atc 'show server_version' | cut -d. -f1)
if [ "$LOCAL_PG_MAJOR" != "$LIVE_PG_MAJOR" ]; then
  printf '\033[33mNOTE: this Mac runs PostgreSQL %s; kilakitu.co.ke runs %s.\033[0m\n' \
         "$LOCAL_PG_MAJOR" "$LIVE_PG_MAJOR"
  echo "      The rehearsal still proves the data survives and the engine starts."
  echo "      Version-specific SQL is checked separately against 15 on the server."
fi

psql -d postgres -qc "DROP DATABASE IF EXISTS $DB" >/dev/null && \
psql -d postgres -qc "CREATE DATABASE $DB" >/dev/null || fail "Could not create $DB"
pg_restore --no-owner --no-privileges -d "$DB" "$DUMP" 2>"$ENGINE_DIR/rehearsal-restore.log" \
  || echo "  (pg_restore reported warnings - see rehearsal-restore.log; usually harmless role/extension notes)"
COUNTS_BEFORE=$(psql -d "$DB" -Atc "select relname||' '||(xpath('/row/c/text()', query_to_xml('select count(*) as c from public.'||relname, false, true, '')))[1]::text from pg_stat_user_tables where schemaname='public' order by 1")
say "Restored live copy into $DB ✓  ($(echo "$COUNTS_BEFORE" | wc -l | tr -d ' ') tables)"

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
say "NEW engine started on the live data: Flyway upgraded it and Hibernate validate passed ✓"
PRODUCTS_API=$(curl -fs "http://localhost:$PORT/api/kilakitu/v1/product/findAll" | python3 -c "import json,sys;print(len(json.load(sys.stdin)))" 2>/dev/null || echo "?")
CLASS_API=$(curl -fs "http://localhost:$PORT/api/kilakitu/v1/classification/findAll" | python3 -c "import json,sys;print(len(json.load(sys.stdin)))" 2>/dev/null || echo "?")
echo "API serves: $PRODUCTS_API products, $CLASS_API collections"

cleanup; trap - EXIT

# ---- Compare -------------------------------------------------------------
q() { psql -d "$DB" -Atc "$1"; }
echo "Flyway history:"; q "select '  V'||version||'  '||description||'  success='||success from flyway_schema_history order by installed_rank"
FAILED=$(q "select count(*) from flyway_schema_history where not success")
COUNTS_AFTER=$(q "select relname||' '||(xpath('/row/c/text()', query_to_xml('select count(*) as c from public.'||relname, false, true, '')))[1]::text from pg_stat_user_tables where schemaname='public' and relname<>'flyway_schema_history' order by 1")
LOST=$(join <(echo "$COUNTS_BEFORE" | sort) <(echo "$COUNTS_AFTER" | sort) | awk '$3<$2{print "  "$1": "$2" -> "$3}')
echo "Rows per table after upgrade:"; echo "$COUNTS_AFTER" | sed 's/^/  /'
psql -d postgres -qc "DROP DATABASE IF EXISTS $DB" >/dev/null
[ -z "$LOST" ] || { echo "ROWS LOST:"; echo "$LOST"; fail "Rows went missing - do NOT deploy. Paste this to your developer."; }
[ "$FAILED" = "0" ] || fail "A migration failed - paste this output to your developer."
DB_PRODUCTS=$(echo "$COUNTS_AFTER" | awk '$1=="tbl_product"{print $2}')
[ "$PRODUCTS_API" = "$DB_PRODUCTS" ] || echo "NOTE: API returned $PRODUCTS_API products, database holds $DB_PRODUCTS - tell your developer."
say "Rehearsal passed ✓  The live database upgrades cleanly and nothing was lost."
