#!/bin/bash
# Read the environment file before the engine does, and say what is wrong.
#
#   sudo bash check-env.sh
#   ENV_FILE=./my.env bash check-env.sh
#
# Every failure here is one you would otherwise meet as a container that will
# not start, or - worse - one that starts and quietly does the wrong thing.
# Nothing secret is printed: where a value has to be described, it is described
# by its length.
#
# This checks the shape of the configuration only. It cannot tell whether the
# M-Pesa credentials are accepted by Safaricom: place a KES 1 test order after
# deploying to prove that.

# deploy.sh passes the file as the first argument; it was ignored, so the
# check always read the default path whatever deploy.env said.
ENV_FILE="${1:-${ENV_FILE:-/etc/kilakitu/engine.env}}"
green(){ printf '  \033[32mOK\033[0m    %s\n' "$1"; }
red(){   printf '  \033[31mFAIL\033[0m  %s\n' "$1"; problems=$((problems+1)); }
warn(){  printf '  \033[33mWARN\033[0m  %s\n' "$1"; warnings=$((warnings+1)); }
problems=0; warnings=0

echo
echo "Environment check - $ENV_FILE"
echo

[ -r "$ENV_FILE" ] || { echo "  Cannot read $ENV_FILE. Run with sudo, or set ENV_FILE."; exit 1; }

# Parse KEY=VALUE only. Deliberately not `source`: pointing this at a file that
# turns out to be a script would run it.
while IFS= read -r line; do
  case "$line" in ''|'#'*) continue ;; esac
  key="${line%%=*}"; value="${line#*=}"
  case "$key" in *[!A-Za-z0-9_]*|'') continue ;; esac
  value="${value%\"}"; value="${value#\"}"; value="${value%\'}"; value="${value#\'}"
  export "$key=$value"
done < "$ENV_FILE"

PERM=$(stat -c %a "$ENV_FILE" 2>/dev/null)
if [ "$PERM" = "600" ] || [ "$PERM" = "400" ]; then
  green "the file itself is not readable by other users (mode $PERM)"
else
  red "mode $PERM - every secret in here is readable by anyone on this box. chmod 600 it."
fi

echo
echo "--- the shop cannot start without these ---"
for v in JWT_SECRET DB_URL DB_USERNAME MPESA_SHORTCODE MPESA_CONSUMER_KEY MPESA_CONSUMER_SECRET MPESA_PASSKEY; do
  val="${!v}"
  if [ -z "$val" ]; then
    red "$v is not set"
  else
    # Length only. The value itself is never printed, by anything in this script.
    green "$v is set (${#val} characters)"
  fi
done

echo
echo "--- and these decide whether it works properly ---"
[ -z "$SMS_TOKEN" ] && red "SMS_TOKEN is empty - no customer gets a verification code or an order confirmation" \
                    || green "SMS_TOKEN is set (${#SMS_TOKEN} characters)"
[ -z "$CORS_ALLOWED_ORIGINS" ] && red "CORS_ALLOWED_ORIGINS is empty - the browser will block every API call" \
                               || green "CORS_ALLOWED_ORIGINS lists $(echo "$CORS_ALLOWED_ORIGINS" | tr ',' '\n' | grep -c .) origin(s)"
case "$CORS_ALLOWED_ORIGINS" in
  *localhost*) warn "CORS_ALLOWED_ORIGINS still contains localhost" ;;
esac

echo
echo "--- the database ---"
case "$DB_URL" in
  *sslmode=require*) green "the database connection requires TLS" ;;
  *localhost*|*127.0.0.1*) warn "the database is local and does not require TLS - fine on one box" ;;
  *) red "DB_URL has no sslmode=require. Managed Postgres refuses the connection, and the error reads like a wrong password." ;;
esac
[ -z "$DB_PASSWORD" ] && warn "DB_PASSWORD is empty" || green "DB_PASSWORD is set (${#DB_PASSWORD} characters)"

if [ "${HIBERNATE_DDL_AUTO:-validate}" = "validate" ]; then
  green "HIBERNATE_DDL_AUTO is validate - the schema is owned by the migrations"
else
  red "HIBERNATE_DDL_AUTO is '$HIBERNATE_DDL_AUTO'. Anything but 'validate' lets Hibernate alter your production schema on the fly."
fi

echo
echo "--- secrets that are not really secrets ---"
# The sandbox values from this project, and Safaricom's published sandbox
# passkey. Finding any of them on a live server means a placeholder was shipped.
case "$JWT_SECRET" in
  c2FuZGJveC1vbmx5*) red "JWT_SECRET is the sandbox placeholder from the development setup" ;;
  "") ;;
  *) [ "${#JWT_SECRET}" -lt 32 ] && red "JWT_SECRET is only ${#JWT_SECRET} characters - generate one with: openssl rand -base64 48" \
                                 || green "JWT_SECRET is ${#JWT_SECRET} characters" ;;
esac
if [ -n "$MPESA_PASSKEY" ] && ! printf '%s' "$MPESA_PASSKEY" | grep -qE '^[0-9a-fA-F]{64}$'; then
  red "MPESA_PASSKEY is not a 64-character passkey (${#MPESA_PASSKEY} characters) - if it is the old finished STK password, extract the passkey; every M-Pesa prompt will fail otherwise"
fi
case "$MPESA_PASSKEY" in
  bfb279f9aa9bdbcf158e97dd71a467cd2*) red "MPESA_PASSKEY is Safaricom's public SANDBOX passkey - no real payment will work" ;;
esac
case "${MPESA_CONSUMER_KEY}${MPESA_CONSUMER_SECRET}${MPESA_SHORTCODE}" in
  *sandbox*|*not-real*|*CHANGE_ME*|*000000*) red "the M-Pesa values still contain placeholder text" ;;
esac
case "${MPESA_TOKEN_URL:-}${MPESA_STK_PUSH_URL:-}" in
  *sandbox.safaricom*) warn "the Daraja URLs point at SANDBOX, not production" ;;
esac

TYPE="${MPESA_TRANSACTION_TYPE:-CustomerPayBillOnline}"
case "$TYPE" in
  CustomerPayBillOnline)  green "MPESA_TRANSACTION_TYPE is set for a PAYBILL" ;;
  CustomerBuyGoodsOnline) green "MPESA_TRANSACTION_TYPE is set for a BUY GOODS till" ;;
  *) red "MPESA_TRANSACTION_TYPE is '$TYPE' - it must be CustomerPayBillOnline or CustomerBuyGoodsOnline" ;;
esac

echo
echo "--- where uploads go ---"
# Files are always kept on this server's disk (the engine has no other storage).
if [ -z "$UPLOAD_PATH" ]; then
  red "UPLOAD_PATH is empty - product photos have nowhere to go"
else
  green "UPLOAD_PATH is $UPLOAD_PATH"
fi
if [ -z "$PRIVATE_UPLOAD_PATH" ]; then
  red "PRIVATE_UPLOAD_PATH is empty - Lipa Mdogo Mdogo documents have nowhere safe to go"
else
  case "$PRIVATE_UPLOAD_PATH" in
    "${UPLOAD_PATH%/}"/*) red "PRIVATE_UPLOAD_PATH is inside UPLOAD_PATH, which nginx serves publicly - ID documents would be downloadable" ;;
    *) green "PRIVATE_UPLOAD_PATH is $PRIVATE_UPLOAD_PATH (outside the public uploads)" ;;
  esac
fi

echo
echo "--- production hygiene ---"
[ "$OTP_LOG_CODES" = "true" ] && red "OTP_LOG_CODES is true - one-time codes are written into the log, so anyone who can read it can sign in as anyone" \
                              || green "OTP_LOG_CODES is off"
[ "$SPRING_PROFILES_ACTIVE" = "prod" ] && green "the prod profile is active - logs go to stdout, no file is written" \
                                       || warn "SPRING_PROFILES_ACTIVE is not 'prod'; a log file will be written alongside stdout"
if [ -z "$MAIL_USERNAME" ] || [ -z "$MAIL_PASSWORD" ]; then
  warn "email is not configured - verification codes will go by SMS only"
else
  green "email is configured as $MAIL_USERNAME"
fi
[ -z "$LOW_STOCK_ALERT_PHONE" ] && warn "LOW_STOCK_ALERT_PHONE is empty - an oversold order is only reported in the log" \
                                || green "oversold and low-stock alerts go to a phone"

echo
echo "--- first boot ---"
if [ -n "$BOOTSTRAP_ADMIN_EMAIL" ] && [ -n "$BOOTSTRAP_ADMIN_PASSWORD" ]; then
  if [ "${#BOOTSTRAP_ADMIN_PASSWORD}" -lt 12 ]; then
    red "BOOTSTRAP_ADMIN_PASSWORD is under 12 characters; the engine will refuse to create the account"
  else
    green "a first admin will be created for $BOOTSTRAP_ADMIN_EMAIL, if the shop has no staff yet"
    echo "        Sign in, change the password, then blank BOOTSTRAP_ADMIN_PASSWORD."
  fi
elif [ -n "$BOOTSTRAP_ADMIN_EMAIL" ]; then
  warn "BOOTSTRAP_ADMIN_EMAIL is set but the password is not - no account will be created"
else
  warn "no bootstrap admin configured. Fine if this shop already has staff; on a brand new database nobody will be able to sign in."
fi

echo
if [ "$problems" -gt 0 ]; then
  echo "  $problems problem(s), $warnings warning(s). Fix the problems before starting the engine."
  exit 1
fi
echo "  No problems, $warnings warning(s)."
echo "  Next: start the engine, then place one real KES 1 M-Pesa order to prove the credentials."
exit 0
