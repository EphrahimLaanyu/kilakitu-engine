#!/usr/bin/env bash
# Move every KilaKitu secret out of application.yml and into one root-only
# environment file, generating fresh values for the two that need no portal.
#
#   sudo bash make-engine-env.sh /opt/kilakitu/application.yml
#
# WHY
# Secrets in application.yml are copied every time anything copies that file -
# into backups, onto laptops, into git. Every one of KilaKitu's production
# credentials reached GitHub that way. An environment file read only by root
# and handed to one systemd service does not travel.
#
# WHAT IS GENERATED HERE, AND WHY ONLY THESE TWO
#   JWT_SECRET   signs sign-in tokens. It is random bytes this machine chooses;
#                nobody issues it. Changing it signs every user out once.
#   DB_PASSWORD  PostgreSQL is local, so this machine owns both ends of it.
#
# WHAT IS CARRIED OVER UNCHANGED, AND WHY
#   The M-Pesa and SMS credentials are issued by Safaricom and the SMS provider.
#   Only an account holder can reissue them, so they are copied across as-is to
#   keep the site working, and listed at the end as still needing rotation.
#   Copying them does not make them safe - they are already public.
set -euo pipefail
umask 077

ROTATE_FLAG=false; ARGS=()
for a in "$@"; do
  if [ "$a" = "--rotate-db-password" ]; then ROTATE_FLAG=true; else ARGS+=("$a"); fi
done
SRC="${ARGS[0]:-/opt/kilakitu/application.yml}"
ENV_DIR="${ENV_DIR:-/etc/kilakitu}"   # overridable so the test suite can run this for real
ENV_FILE="$ENV_DIR/engine.env"   # the ENV_FILE in deploy.env must name this same file
[ -f "$SRC" ] || { echo "Cannot read $SRC"; exit 1; }

# Pull a value out of the existing YAML without printing it anywhere.
yget() { python3 - "$SRC" "$1" <<'PY'
import re, sys
text = open(sys.argv[1], encoding="utf-8", errors="ignore").read()
path  = sys.argv[2].split(".")
# Walk the indentation rather than importing a YAML library: this runs on a
# production server where installing packages is not welcome.
depth, out = 0, ""
for line in text.splitlines():
    if not line.strip() or line.lstrip().startswith("#"):
        continue
    indent = len(line) - len(line.lstrip())
    key, _, rest = line.strip().partition(":")
    if depth < len(path) and key == path[depth] and indent == 2 * depth:
        if depth == len(path) - 1:
            out = rest.strip().strip('"\'')
            break
        depth += 1
print(out)
PY
}

mkdir -p "$ENV_DIR"; chmod 700 "$ENV_DIR"
[ -f "$ENV_FILE" ] && cp -p "$ENV_FILE" "$ENV_FILE.$(date +%Y%m%d-%H%M%S).bak"

# 64 random bytes. Long enough that guessing is not a strategy, and base64 so
# it survives being pasted through a shell.
NEW_JWT=$(openssl rand -base64 64 | tr -d '\n')
# No shell metacharacters: this value goes into a JDBC URL and a psql command.
#
# Deliberately NOT "tr -dc ... </dev/urandom | head -c 40". head closes the pipe
# as soon as it has its 40 characters, tr dies of SIGPIPE, and with pipefail set
# that becomes a fatal error - the script exits 141 having written nothing. Here
# openssl produces a finite amount and every stage reads all of it.
NEW_DBPASS=$(openssl rand -base64 48 | tr -d '\n+/=' | cut -c1-40)

DB_URL=$(yget spring.datasource.url)
DB_USER=$(yget spring.datasource.username)
OLD_DBPASS=$(yget spring.datasource.password)
# The new layout's photo folder, the same as UPLOADS in deploy.env. The old
# application.yml points at /opt/kilakitu/images, and deploy.sh refuses any
# other value.
UPLOAD=/var/lib/kilakitu/uploads

# The database password is KEPT by default. Changing it means the old engine
# can no longer log in, which turns a rollback into a second emergency. The
# database only listens on this server, so rotate it later, on a quiet day:
#   sudo bash make-engine-env.sh --rotate-db-password   (then the ALTER USER it prints)
if $ROTATE_FLAG; then
  DBPASS=$NEW_DBPASS; ROTATED=true
else
  DBPASS=$OLD_DBPASS; ROTATED=false
fi

cat > "$ENV_FILE" <<ENVEOF
# KilaKitu engine secrets. Read by systemd only; mode 600, owner root.
# Generated $(date -Is). Never commit this file, never copy it to a laptop.

DB_URL=$DB_URL
DB_USERNAME=$DB_USER
DB_PASSWORD=$DBPASS

# Fresh signing key - every existing sign-in token stops working when the
# engine restarts with this. That is the point: the old key is on GitHub.
JWT_SECRET=$NEW_JWT

# Carried over from application.yml. STILL EXPOSED - reissue in the Daraja
# portal and replace the three values below.
MPESA_SHORTCODE=$(yget mpesa.paybill.shortcode)
# The old config kept the FINISHED STK password - base64(shortcode + passkey +
# timestamp), built once in Sept 2023 - not the passkey. The engine builds that
# password itself on every request, so it needs the raw 64-character passkey;
# copying the old value as-is made Safaricom reject every prompt. Pull it out.
MPESA_PASSKEY=$(yget mpesa.express.password)
if ! printf '%s' "$MPESA_PASSKEY" | grep -qE '^[0-9a-fA-F]{64}$'; then
  MPESA_PASSKEY=$(printf '%s' "$MPESA_PASSKEY" | python3 -c 'import sys,re,base64
v=sys.stdin.read().strip()
try:
    m=re.fullmatch(r"\d{5,7}([0-9a-f]{64})\d{14}", base64.b64decode(v).decode())
    print(m.group(1) if m else v)
except Exception:
    print(v)')
fi
MPESA_CONSUMER_KEY=$(yget mpesa.express.consumer.key)
MPESA_CONSUMER_SECRET=$(yget mpesa.express.consumer.secret)

# Carried over. STILL EXPOSED - reissue with the SMS provider.
SMS_TOKEN=$(yget sms.token)

UPLOAD_PATH=$UPLOAD
# NOT inside UPLOAD_PATH: nginx serves everything under that folder publicly,
# and this one holds ID documents and payslips.
PRIVATE_UPLOAD_PATH=/var/lib/kilakitu/private-uploads
HIBERNATE_DDL_AUTO=validate

# Which sites may call the API from a browser.
CORS_ALLOWED_ORIGINS=https://kilakitu.co.ke,https://www.kilakitu.co.ke,https://admin.kilakitu.co.ke
MPESA_TRANSACTION_TYPE=CustomerPayBillOnline
OTP_LOG_CODES=false

# Staff alerts by SMS (late payments, unmatched M-Pesa payments, oversold
# orders). Put the shop phone here, as 2547XXXXXXXX.
LOW_STOCK_ALERT_PHONE=
ENVEOF

chmod 600 "$ENV_FILE"; chown root:root "$ENV_FILE" 2>/dev/null || true

# Every variable the engine requires must be present AND non-empty, or the
# service starts, fails to resolve a placeholder, and stops - at which point
# the site is down and the cause is a blank line in a file nobody looks at.
MISSING=""
for v in DB_URL DB_USERNAME DB_PASSWORD JWT_SECRET MPESA_SHORTCODE \
         MPESA_PASSKEY MPESA_CONSUMER_KEY MPESA_CONSUMER_SECRET SMS_TOKEN UPLOAD_PATH; do
  grep -qE "^$v=.+$" "$ENV_FILE" || MISSING="$MISSING $v"
done
if [ -n "$MISSING" ]; then
  echo "INCOMPLETE - these were not found in $SRC:$MISSING"
  echo "The engine will not start without them. Fill them in by hand, then re-check."
  exit 1
fi

echo "Wrote $ENV_FILE  ($(stat -c '%a %U:%G' "$ENV_FILE"), $(grep -c '^[A-Z]' "$ENV_FILE") settings)"
echo
if $ROTATED; then
echo "NOT APPLIED YET. The database still uses the old password."
echo "Change the password PostgreSQL expects, to match the file, then restart the engine:"
echo "       sudo -u postgres psql -c \"ALTER USER \\\"$DB_USER\\\" WITH PASSWORD '\$(grep ^DB_PASSWORD= $ENV_FILE | cut -d= -f2-)'\""
else
echo "The database password was kept as it is, so nothing else has to change today."
fi
echo
echo "The old database password was ${#OLD_DBPASS} characters long."
echo
echo "STILL TO ROTATE BY HAND (these are on GitHub and copying them did not help):"
echo "  - M-Pesa passkey, consumer key, consumer secret : Daraja portal, your app"
echo "  - SMS provider token                            : provider dashboard"
echo "  Replace the values in $ENV_FILE, then restart the engine. Nothing else changes."
