#!/usr/bin/env bash
# KilaKitu live-server survey. READ-ONLY: changes nothing, restarts nothing.
#
# Run ON THE LIVE SERVER:   sudo bash server-survey.sh
# It writes one file:       ~/kilakitu-survey-<date>.txt   (plus a schema dump)
# Copy both to your Mac, into Desktop/kilakitu-platform/deploy-notes/, and
# tell your developer. No passwords or secret values are written: environment
# variables are listed by NAME only.
set -u
cd /tmp            # postgres cannot read root's home; stops a cwd warning on every psql
TS=$(date +%Y%m%d-%H%M)
OUT="$HOME/kilakitu-survey-$TS.txt"
SCHEMA="$HOME/kilakitu-live-schema-$TS.sql"
exec > >(tee "$OUT") 2>&1
h(){ printf '\n===== %s =====\n' "$*"; }
mask(){ sed -E 's/(password|passwd|secret|key|token|pass)=([^ ]+)/\1=***MASKED***/Ig'; }

h "machine"
date; hostname; uname -a; cat /etc/os-release 2>/dev/null | head -3
uptime; free -h; df -h / /var /opt /home 2>/dev/null | sort -u

h "java"
for j in $(ls -d /usr/lib/jvm/*/bin/java 2>/dev/null) $(command -v java); do echo "$j: $($j -version 2>&1 | head -1)"; done

h "what is listening"
ss -ltnp 2>/dev/null | awk 'NR==1||/:(80|443|8080|8085|5432|3000|4200|4300)\b/'

h "running java / node processes (arguments masked)"
ps -eo pid,user,etime,args | grep -E '[j]ava|[n]ode|[p]m2' | mask | cut -c1-400

h "engine process environment: variable NAMES only"
for pid in $(pgrep -f 'java.*(jar|engine)'); do
  echo "pid $pid cwd=$(readlink /proc/$pid/cwd)"
  tr '\0' '\n' < /proc/$pid/environ 2>/dev/null | cut -d= -f1 | grep -vE '^(PATH|HOME|LANG|PWD|SHLVL|_|TERM|USER|LOGNAME|SHELL|INVOCATION_ID|JOURNAL_STREAM|SYSTEMD_EXEC_PID|MAIL|OLDPWD|LS_COLORS)$' | sort | tr '\n' ' '; echo
  echo "open jar: $(ls -l /proc/$pid/fd 2>/dev/null | grep -o '/[^ ]*\.jar' | sort -u | tr '\n' ' ')"
done

h "systemd services mentioning kilakitu/java"
grep -rlE 'kilakitu|java' /etc/systemd/system/*.service /lib/systemd/system/*.service 2>/dev/null | while read -r f; do
  echo "--- $f"; grep -vE '^\s*#' "$f" | mask | grep -vE '^\s*Environment=.*(PASS|SECRET|KEY|TOKEN)'
  echo "status: $(systemctl is-active "$(basename "$f")" 2>/dev/null) / enabled: $(systemctl is-enabled "$(basename "$f")" 2>/dev/null)"
done
command -v pm2 >/dev/null && { echo "--- pm2"; pm2 list 2>/dev/null; }
command -v docker >/dev/null && { echo "--- docker"; docker ps --format '{{.Names}} {{.Image}} {{.Ports}}' 2>/dev/null; }

h "nginx (server names, roots, proxies, ssl, limits)"
nginx -v 2>&1
nginx -T 2>/dev/null | grep -nE '^# configuration file|server_name|listen|root |alias |location|proxy_pass|ssl_certificate|client_max_body_size|gzip|try_files|return 30' | mask

h "web roots: size and what is in them"
for r in $(nginx -T 2>/dev/null | awk '$1=="root"{gsub(";","",$2);print $2}' | sort -u) /var/www/html; do
  [ -d "$r" ] || continue
  echo "--- $r  ($(du -sh "$r" 2>/dev/null | cut -f1))"
  echo "  index.html: $(ls -l "$r/index.html" 2>/dev/null | awk '{print $6,$7,$8}')"
  echo "  images (png/jpg/jpeg/svg/webp/gif) at top level: $(find "$r" -maxdepth 1 -type f \( -iname '*.png' -o -iname '*.jp*g' -o -iname '*.svg' -o -iname '*.webp' -o -iname '*.gif' \) | wc -l)"
  # posix-extended to match deploy.sh. find's default dialect is emacs-style,
  # and two scripts answering the same question in different dialects is how a
  # count of 0 gets believed.
  echo "  uploaded photos (<13-digit-timestamp>_name): $(find "$r" -maxdepth 1 -type f -regextype posix-extended -regex '.*/[0-9]{13}_.*' | wc -l)"
  echo "  files in SUBFOLDERS (the copy step only takes the top level): $(find "$r" -mindepth 2 -type f | wc -l)"
  echo "  js bundles: $(ls "$r"/main*.js 2>/dev/null | tr '\n' ' ')"
done
for d in /opt/kilakitu /opt/kilakitu/uploads /var/lib/kilakitu /home/*/uploads /root/uploads; do
  [ -d "$d" ] && echo "--- $d: $(find "$d" -maxdepth 1 -type f | wc -l) files, $(du -sh "$d" 2>/dev/null | cut -f1)"
done

h "tls certificates"
ls /etc/letsencrypt/live 2>/dev/null
certbot certificates 2>/dev/null | grep -E 'Certificate Name|Domains|Expiry'

h "postgres"
sudo -u postgres psql -Atc "select version()" 2>/dev/null
sudo -u postgres psql -Atc "select datname, pg_size_pretty(pg_database_size(datname)) from pg_database where not datistemplate" 2>/dev/null
DB=$(sudo -u postgres psql -Atc "select datname from pg_database where datname ilike '%kilakitu%' order by pg_database_size(datname) desc limit 1" 2>/dev/null)
echo "kilakitu database: ${DB:-NOT FOUND}"
if [ -n "$DB" ]; then
  echo "--- row counts"
  sudo -u postgres psql -d "$DB" -Atc "select relname, n_live_tup from pg_stat_user_tables order by relname"
  echo "--- flyway history present? $(sudo -u postgres psql -d "$DB" -Atc "select to_regclass('public.flyway_schema_history') is not null")"
  echo "--- duplicate order references (would block unique constraints later)"
  sudo -u postgres psql -d "$DB" -Atc "select 'orderid', count(*) from (select upper(orderid) from tbl_order where orderid is not null group by 1 having count(*)>1) x union all select 'paybillref', count(*) from (select paybillref from tbl_order where paybillref is not null group by 1 having count(*)>1) y" 2>&1
  echo "--- staff accounts: $(sudo -u postgres psql -d "$DB" -Atc "select role, count(*) from tbl_user group by role" 2>&1 | tr '\n' ' ')"
  sudo -u postgres pg_dump --schema-only --no-owner --no-privileges "$DB" > "$SCHEMA" && echo "schema dump (no data): $SCHEMA"
fi

h "missing product photos: search the WHOLE server for them"
# 99 photo files referenced by products return 404 on the live site (checked
# 19 Sep 2026). Look everywhere on this machine - old deploy folders, home
# directories, backups, archives - before giving up on them.
if [ -n "${DB:-}" ]; then
  sudo -u postgres psql -d "$DB" -Atc "select coverimage from tbl_product where coverimage is not null union select name from tbl_product_images where name is not null" | sort -u > /tmp/kk-referenced.txt
  WEBROOTS=$(nginx -T 2>/dev/null | awk '$1=="root"{gsub(";","",$2);print $2}' | sort -u)
  : > /tmp/kk-missing.txt
  while IFS= read -r f; do
    hit=""; for r in $WEBROOTS /opt/kilakitu/uploads; do [ -f "$r/$f" ] && hit=1 && break; done
    [ -z "$hit" ] && echo "$f" >> /tmp/kk-missing.txt
  done < /tmp/kk-referenced.txt
  echo "referenced by products: $(wc -l < /tmp/kk-referenced.txt), not in web root: $(wc -l < /tmp/kk-missing.txt)"
  find / -xdev \( -path /proc -o -path /sys -o -path /dev -o -path /run \) -prune -o -type f -regex '.*/[0-9]\{13\}_[^/]*' -print 2>/dev/null > /tmp/kk-all-photos.txt
  FOUND=0
  while IFS= read -r f; do
    loc=$(grep -m1 "/$f\$" /tmp/kk-all-photos.txt || true)
    [ -n "$loc" ] && { echo "  FOUND: $loc"; FOUND=$((FOUND+1)); }
  done < /tmp/kk-missing.txt
  echo "missing photos found elsewhere on disk: $FOUND"
  echo "--- archives that might hold old deploys:"
  find / -xdev \( -path /proc -o -path /sys \) -prune -o -type f \( -name '*.zip' -o -name '*.tar' -o -name '*.tar.gz' -o -name '*.tgz' \) -size +1M -print 2>/dev/null | grep -viE 'node_modules|/usr/|/snap/' | head -20
  cp /tmp/kk-missing.txt "$HOME/kilakitu-missing-photos-$TS.txt"
fi

h "who has been calling the M-Pesa callback URLs (source IPs)"
zcat -f /var/log/nginx/access.log* 2>/dev/null | grep -E '/mps/(c2b|expresscallback)' | awk '{print $1, $7}' | sed -E 's/\?.*//' | sort | uniq -c | sort -rn | head -20

h "existing backups / cron"
crontab -l 2>/dev/null | grep -v '^#'; ls /etc/cron.d 2>/dev/null
ls -lt /var/backups 2>/dev/null | head -5

h "done"
echo "Report: $OUT"
echo "Schema: $SCHEMA"
