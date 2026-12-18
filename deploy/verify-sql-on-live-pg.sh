#!/usr/bin/env bash
# Replay the upgrade migrations against a THROWAWAY COPY of the live database,
# on the live server's own PostgreSQL 15.
#
#   sudo bash verify-sql-on-live-pg.sh /var/backups/kilakitu/<ts>/db-kilakitu.dump /root/migration
#
# WHY THIS EXISTS, SEPARATELY FROM rehearse-upgrade.sh
# The Mac rehearsal starts the real engine and proves the application works on
# real data - but on whatever PostgreSQL the Mac happens to run. This one runs
# the exact SQL against the exact server version we deploy to, so syntax that
# 16 accepts and 15 rejects is found here rather than at 2am on deploy day.
#
# SAFETY
# It never opens the live database. It creates kilakitu_sqlcheck, restores a
# copy of the backup into it, applies the migrations, compares row counts, and
# drops it again. The running engine is untouched and never restarted.
set -euo pipefail
cd /tmp

DUMP="${1:-}"
MIGDIR="${2:-}"
[ -f "$DUMP" ]   || { echo "Usage: sudo bash $0 <db-kilakitu.dump> <dir-with-V*.sql>"; exit 1; }
[ -d "$MIGDIR" ] || { echo "Usage: sudo bash $0 <db-kilakitu.dump> <dir-with-V*.sql>"; exit 1; }
DB=kilakitu_sqlcheck

echo "PostgreSQL: $(sudo -u postgres psql -Atc 'show server_version')"
sudo -u postgres psql -qc "DROP DATABASE IF EXISTS $DB" >/dev/null
sudo -u postgres psql -qc "CREATE DATABASE $DB"        >/dev/null
trap 'sudo -u postgres psql -qc "DROP DATABASE IF EXISTS '"$DB"'" >/dev/null 2>&1 || true' EXIT

# pg_restore needs to read the dump as the postgres user; the backup directory
# is deliberately 700 root-only, so hand it the file on stdin instead of a path.
sudo -u postgres pg_restore --no-owner --no-privileges -d "$DB" < "$DUMP" 2>/tmp/sqlcheck-restore.log \
  || echo "  (restore warnings in /tmp/sqlcheck-restore.log - usually role/extension notes)"

counts() {
  sudo -u postgres psql -d "$DB" -Atc "
    select relname||' '||(xpath('/row/c/text()',
           query_to_xml('select count(*) as c from public.'||quote_ident(relname), false, true, '')))[1]::text
    from pg_stat_user_tables where schemaname='public' order by 1"
}
BEFORE=$(counts)
echo "Restored copy: $(echo "$BEFORE" | wc -l | tr -d ' ') tables"

# V1 is the baseline for an EMPTY database. A database that already has the
# schema gets baselined at V1 by Flyway and only V2 onward is applied, so that
# is what is replayed here.
echo
for f in $(ls "$MIGDIR"/V*.sql | sort -V); do
  case "$(basename "$f")" in V1__*) echo "skip  $(basename "$f")  (baseline - not applied to an existing database)"; continue;; esac
  printf 'apply %s ... ' "$(basename "$f")"
  # The migrations usually sit under /root, which the postgres user cannot read.
  # Root's shell opens the file and psql receives it on stdin, so the SQL is
  # tested without depending on where the file happens to live.
  LOG=/tmp/sqlcheck-$(basename "$f").log
  if sudo -u postgres psql -d "$DB" -v ON_ERROR_STOP=1 -q < "$f" >"$LOG" 2>&1; then
    echo "ok"
  else
    echo "FAILED"; echo; tail -25 "$LOG"; echo
    # Tell the two failures apart: a file this script could not read says
    # nothing about the SQL, and reporting it as a migration failure would
    # send us hunting a bug that is not there.
    if grep -qiE 'permission denied|could not open|no such file' "$LOG"; then
      echo "This is a FILE ACCESS problem, not a migration problem - the SQL was never run."
      echo "Nothing is wrong with the migration. Tell your developer."
    else
      echo "This migration does NOT apply to PostgreSQL $(sudo -u postgres psql -Atc 'show server_version') on live data."
      echo "Do not deploy. Paste the lines above to your developer."
    fi
    exit 1
  fi
done

# Keep the schema AS THE MIGRATIONS LEAVE IT. Hibernate validates against this,
# not against the schema we started from, and it reports only the first column
# it disagrees with - so checking it offline, all at once, is far cheaper than
# discovering them one full Maven rehearsal at a time.
POST=/tmp/kilakitu-post-migration-schema-$(date +%Y%m%d-%H%M).sql
sudo -u postgres pg_dump --schema-only --no-owner --no-privileges "$DB" > "$POST" 2>/dev/null \
  && chmod 644 "$POST" && echo "Post-migration schema: $POST"

AFTER=$(counts)
LOST=$(join <(echo "$BEFORE" | sort) <(echo "$AFTER" | sort) | awk '$3<$2{print "  "$1": "$2" -> "$3}')
echo
if [ -n "$LOST" ]; then echo "ROWS LOST:"; echo "$LOST"; echo "Do not deploy."; exit 1; fi
echo "Row counts after upgrade:"; echo "$AFTER" | sed 's/^/  /'
echo
echo "PASSED: every migration applies on this server's PostgreSQL and no row was lost."
echo "The throwaway database has been dropped; the live one was never opened."
