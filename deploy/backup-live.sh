#!/usr/bin/env bash
# Full backup of the live KilaKitu server BEFORE any upgrade. Changes nothing
# on the running site; only writes into /var/backups/kilakitu/<timestamp>/.
#
#   sudo bash backup-live.sh                 # auto-detects the database
#   sudo DB=kilakitu bash backup-live.sh
#
# What it saves: the database (pg_dump custom format), every nginx web root
# (which is where the product photos live today), the running engine JAR, the
# nginx config, and any KilaKitu env/service files (mode 600).
set -euo pipefail
cd /tmp            # postgres cannot read root's home; stops a cwd warning on every psql
TS=$(date +%Y%m%d-%H%M%S)
DEST=/var/backups/kilakitu/$TS
mkdir -p "$DEST"; chmod 700 /var/backups/kilakitu "$DEST"

DB=${DB:-$(sudo -u postgres psql -Atc "select datname from pg_database where datname ilike '%kilakitu%' order by pg_database_size(datname) desc limit 1")}
[ -n "$DB" ] || { echo "Could not find the KilaKitu database; run with DB=<name>"; exit 1; }

echo "1/5 database $DB"
sudo -u postgres pg_dump -Fc "$DB" > "$DEST/db-$DB.dump"
pg_restore -l "$DEST/db-$DB.dump" >/dev/null                    # proves the archive is readable (root: the dir is 700)
sudo -u postgres psql -d "$DB" -Atc "select relname||' '||n_live_tup from pg_stat_user_tables order by 1" > "$DEST/row-counts.txt"

echo "2/5 web roots (product photos live here today)"
for r in $(nginx -T 2>/dev/null | awk '$1=="root"{gsub(";","",$2);print $2}' | sort -u); do
  [ -d "$r" ] && tar -czf "$DEST/webroot$(echo "$r" | tr / _).tgz" -C / "${r#/}"
done

echo "3/5 engine JAR"
for pid in $(pgrep -f 'java.*jar' || true); do
  for j in $(tr '\0' '\n' < /proc/$pid/cmdline | grep '\.jar$'); do
    [ "${j:0:1}" = / ] || j="$(readlink /proc/$pid/cwd)/$j"
    cp -p "$j" "$DEST/" && echo "   $j"
  done
done

echo "4/5 config"
tar -czf "$DEST/nginx-conf.tgz" -C / etc/nginx
for f in /etc/kilakitu /opt/kilakitu/*.env /opt/kilakitu/*.properties /opt/kilakitu/*.yml /etc/systemd/system/*kilakitu* ; do
  [ -e "$f" ] && cp -rp "$f" "$DEST/" 2>/dev/null || true
done
chmod -R go-rwx "$DEST"

echo "5/5 checksums"
# Every file, including those inside copied folders (/etc/kilakitu is one).
# "sha256sum *" stopped the backup - and with it the whole deploy - on the
# first folder it met.
( cd "$DEST" && find . -type f ! -name SHA256SUMS -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS )
du -sh "$DEST"
echo
echo "Backup complete: $DEST"
echo "Copy db-$DB.dump to your Mac for the upgrade rehearsal (it contains customer data - keep it private)."
