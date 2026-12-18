#!/usr/bin/env bash
# Builds everything the live server needs, on this Mac, into one folder:
#   release-<date>/kilakitu-engine.jar   the API (Spring Boot executable jar)
#   release-<date>/web/                  the storefront (kilakitu.co.ke)
#   release-<date>/admin/                the admin (admin.kilakitu.co.ke)
#   release-<date>/VERSIONS              what was built, from which commit
#   release-<date>/SHA256SUMS            checksums of all three artifacts
#
# Runs the engine's tests, the storefront tests and the admin tests first and
# stops if any fail. Nothing is uploaded and nothing is deployed.
#
#   bash ~/Desktop/kilakitu-platform/kilakituengine/scripts/build-release.sh
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$ROOT/release-$(date +%Y%m%d-%H%M)"
say(){ printf '\n\033[1m%s\033[0m\n' "$*"; }
ok(){ printf '   \033[32mok\033[0m %s\n' "$*"; }
fail(){ printf '\n\033[31mSTOPPED: %s\033[0m\n' "$*"; exit 1; }

say "0/4 Checking this machine has what the build needs"

# Java 17+. The engine is Spring Boot 3; Java 11 cannot compile it, and the
# error it gives if you try does not say so plainly.
if [ -x /usr/libexec/java_home ] && /usr/libexec/java_home -v 17+ >/dev/null 2>&1; then
  JAVA_HOME="$(/usr/libexec/java_home -v 17+)"; export JAVA_HOME
  ok "Java $("$JAVA_HOME/bin/java" -version 2>&1 | head -1 | sed 's/.*version "\([^"]*\)".*/\1/') at $JAVA_HOME"
else
  fail "Java 17 or newer not found on this Mac.
   Install it with:  brew install --cask temurin@17
   then open a new Terminal and run this script again."
fi

command -v node >/dev/null || fail "Node not found. Install with: brew install node@18"
command -v npx  >/dev/null || fail "npx not found (comes with Node)."
ok "Node $(node -v)"

# Karma needs a Chrome to run the unit tests in.
if [ -n "${CHROME_BIN:-}" ] && [ -x "${CHROME_BIN}" ]; then
  ok "Chrome for tests: $CHROME_BIN"
elif [ -x "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome" ]; then
  export CHROME_BIN="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
  ok "Chrome for tests: $CHROME_BIN"
else
  fail "Google Chrome not found, and the unit tests need it.
   Install Chrome, or point CHROME_BIN at a Chromium binary and run again."
fi

for r in kilakituengine kilakituweb kilakituadmin; do
  [ -d "$ROOT/$r" ] || fail "$ROOT/$r not found"
done
mkdir -p "$OUT"

say "1/4 Engine: clean build and tests"
( cd "$ROOT/kilakituengine" && sh ./mvnw -q -Prelease clean package ) > "$OUT/engine-build.log" 2>&1 \
  || { tail -40 "$OUT/engine-build.log"; fail "engine build or tests failed - full log: $OUT/engine-build.log"; }

# Spring Boot leaves two files in target/: the executable jar and the plain one
# it repackaged, named *.jar.original. Pick the executable one by looking
# inside, not by name, so a stale jar cannot be shipped by mistake.
JAR=""
for candidate in "$ROOT"/kilakituengine/target/*.jar; do
  [ -f "$candidate" ] || continue
  # Ask unzip for the entry directly: piping into grep -q makes grep exit at the
  # first match, unzip die on the broken pipe, and pipefail call a good jar bad.
  if unzip -l "$candidate" "BOOT-INF/classes/*" >/dev/null 2>&1; then JAR="$candidate"; break; fi
done
[ -n "$JAR" ] || fail "no executable Spring Boot jar in kilakituengine/target - log: $OUT/engine-build.log"
cp "$JAR" "$OUT/kilakitu-engine.jar"

# The migrations have to travel inside the jar, or the engine starts against an
# empty database and Hibernate's validate refuses to boot.
MIGRATIONS=$(unzip -l "$OUT/kilakitu-engine.jar" "BOOT-INF/classes/db/migration/V*.sql" 2>/dev/null | grep -cE "V[0-9]+__.*\.sql" || true)
[ "$MIGRATIONS" -ge 1 ] || fail "no Flyway migrations inside the jar (expected db/migration/V*.sql)"
# Developer-only config (this Mac's database, JWT and M-Pesa values) must never
# ship. The release profile leaves it out; this check makes sure it stayed out.
# (application-local.yml.example is an empty template and is fine to ship.)
LOCALCFG=$(unzip -l "$OUT/kilakitu-engine.jar" "BOOT-INF/classes/application-local*" 2>/dev/null | grep -cE "application-local[^ /]*\.(yml|yaml|properties)$" || true)
if [ "$LOCALCFG" -gt 0 ]; then
  rm -f "$OUT/kilakitu-engine.jar"
  fail "application-local config is inside the engine jar - it holds this Mac's keys and must not ship"
fi
ok "$(basename "$JAR") -> kilakitu-engine.jar, $MIGRATIONS migrations inside"

build_front() {
  repo="$1"; name="$2"; step="$3"; expect_api="$4"
  say "$step $repo: install, tests, production build"
  rm -rf "$ROOT/$repo/dist"
  ( cd "$ROOT/$repo" \
      && npm ci --no-audit --no-fund \
      && npx ng test --watch=false --browsers=ChromeHeadless \
      && npx ng build --configuration production ) > "$OUT/$name-build.log" 2>&1 \
    || { tail -40 "$OUT/$name-build.log"; fail "$repo failed - full log: $OUT/$name-build.log"; }

  # Karma exits 0 when it runs no tests at all - which is what a compile error
  # in a .spec.ts looks like from here. A green build that tested nothing is
  # worse than a red one, so say so.
  if grep -qE "Executed 0 of 0|TOTAL: 0 SUCCESS" "$OUT/$name-build.log"; then
    fail "$repo ran zero tests (usually a compile error in a .spec.ts) - full log: $OUT/$name-build.log"
  fi
  passed=$(grep -oE "TOTAL: [0-9]+ SUCCESS" "$OUT/$name-build.log" | tail -1 | grep -oE "[0-9]+" || echo "?")

  dist=$(find "$ROOT/$repo/dist" -maxdepth 1 -mindepth 1 -type d | head -1)
  [ -n "$dist" ] && [ -f "$dist/index.html" ] || fail "$repo produced no dist/*/index.html"
  mkdir -p "$OUT/$name"
  cp -R "$dist"/. "$OUT/$name"/

  # A production bundle that still points at a development or wrong API host is
  # the failure that looks like "the server is down" after a deploy.
  grep -rqF "$expect_api" "$OUT/$name"/*.js \
    || fail "$name bundle does not contain the expected API host $expect_api - check src/environments/environment.prod.ts"
  hashed=$(ls "$OUT/$name" | grep -cE '^main\.[a-f0-9]{8,}\.js$' || true)
  [ "$hashed" -ge 1 ] || fail "$name does not look like a production build (no content-hashed main.*.js)"
  ok "$name: $passed tests passed, built from $(basename "$dist"), API host $expect_api"
}

build_front kilakituweb   web   "2/4" "https://www.kilakitu.co.ke"
build_front kilakituadmin admin "3/4" "https://www.kilakitu.co.ke"

say "4/4 Recording what was built"
{
  echo "Built: $(date '+%Y-%m-%d %H:%M %Z')"
  for r in kilakituengine kilakituweb kilakituadmin; do
    printf '%-16s %s  (%s uncommitted file(s))\n' "$r" \
      "$(cd "$ROOT/$r" && git rev-parse --short HEAD)" \
      "$(cd "$ROOT/$r" && git status --short | wc -l | tr -d ' ')"
  done
  "$JAVA_HOME/bin/java" -version 2>&1 | head -1
  echo "node $(node -v)"
} > "$OUT/VERSIONS"

( cd "$OUT" && { shasum -a 256 kilakitu-engine.jar; find web admin -type f \( -name '*.js' -o -name 'index.html' \) | sort | xargs shasum -a 256; } > SHA256SUMS )

say "Release built: $OUT"
cat "$OUT/VERSIONS"
echo
echo "Next: copy this folder to the server next to deploy.sh as release/, then"
echo "      sudo bash deploy.sh          (dry run, changes nothing)"
