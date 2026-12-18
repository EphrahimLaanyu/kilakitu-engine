#!/usr/bin/env python3
"""Find credentials in the KilaKitu repositories - in the files as they stand,
in everything git still remembers, and in the built front-end bundles.

WHY ALL THREE PLACES
Deleting a secret from a file does not remove it. Git keeps every version of
every file forever, so a token committed once is readable by anyone who can
clone the repository, at any point in the future, no matter how many times it
has since been edited out. Commenting a secret out is weaker still - the value
is right there in the current file. And a secret in an Angular bundle is not a
secret at all: it is served to every visitor.

    python3 scripts/scan_secrets.py [root]        # default: repo parent folder

Exit status
    0  nothing live is exposed
    1  a credential is in a working file or a built bundle - fix before release
    2  only history findings - the value must be rotated, history cannot be unsaid

Nothing is ever printed in full: findings are shown as a fingerprint, enough to
match two sightings of the same value, never enough to use it.
"""
import hashlib, os, re, subprocess, sys

# Each rule is (name, pattern, severity, scope).
#
# SCOPE IS THE WHOLE TRICK. The first version of this scanner flagged every
# Angular form field called "password" and every base64 blob inside pdfmake and
# vfs_fonts - 60 findings, none of them real. A scanner nobody reads protects
# nothing, so each rule now says WHERE its shape actually means a credential:
#
#   "config"  yml/properties/env/json/xml/conf - a password here IS a password
#   "source"  java/ts/dart/js hand-written code - a hard-coded key
#   "any"     shapes that are unmistakable wherever they appear (AIza..., PEM)
#
# Minified files are excluded from the shape-only rules: random-looking runs of
# base64 and hex are what minifiers and embedded fonts are made of.
RULES = [
    ("M-Pesa passkey / express password",
     re.compile(r'(?i)(pass(key|word)|secret)\s*[:=]\s*["\']?([A-Za-z0-9+/]{60,}={0,2})'), "critical", "any"),
    ("Safaricom consumer key or secret",
     re.compile(r'(?i)consumer[_-]?(key|secret)\s*[:=]\s*["\']?([A-Za-z0-9]{20,})'), "critical", "any"),
    ("SMS provider token or API key",
     re.compile(r'(?i)\b(sms|advanta|mobilesasa)[a-z_.]*\s*[:=]\s*["\']?([A-Za-z0-9._-]{16,})'), "critical", "any"),
    ("bare 32-character hex API key",
     re.compile(r'(?<![A-Za-z0-9])[0-9a-f]{32}(?![A-Za-z0-9])'), "high", "config+source"),
    ("JWT signing key",
     re.compile(r'(?i)(jwt[a-z-]*|secret-key)\s*[:=]\s*["\']?([A-Za-z0-9+/]{32,}={0,2})'), "critical", "any"),
    ("password in a configuration file",
     re.compile(r'(?i)^\s*(?:[a-z0-9_.-]*pass(?:word|key)?)\s*[:=]\s*["\']?([^\s"\'${}<>#]{6,})',
                re.IGNORECASE | re.MULTILINE), "high", "config"),
    # YAML nests: "sms:" on one line, "token:" on the next. A rule that keys off
    # the provider's name never sees the value. This one keys off the FIELD,
    # which is where credentials actually sit, whatever they are called above.
    ("API token or key in a configuration file",
     # "key" and "secret" on their own are included because YAML nests them
     # under a parent - mpesa.express.consumer.key is just "key:" on its line.
     # The 16-character minimum keeps ordinary settings out.
     re.compile(r'(?im)^\s*(token|api[_-]?key|apikey|auth[_-]?token|access[_-]?token|passkey'
                r'|consumer[_-]?(?:key|secret)|key|secret)'
                r'\s*[:=]\s*["\']?([A-Za-z0-9._\-+/]{16,}={0,2})\s*$'), "critical", "config"),
    ("Firebase database URL",
     re.compile(r'https://[a-z0-9-]+\.firebaseio\.com|https://[a-z0-9-]+-default-rtdb\.[a-z0-9.-]*firebasedatabase\.app'), "high", "any"),
    ("Google / Firebase API key",
     re.compile(r'\bAIza[0-9A-Za-z_-]{35}\b'), "critical", "any"),
    ("private key block",
     re.compile(r'-----BEGIN (RSA |EC |OPENSSH |PGP )?PRIVATE KEY-----'), "critical", "any"),
]

CONFIG_EXT = {".yml", ".yaml", ".properties", ".env", ".json", ".conf", ".xml", ".cfg", ".ini"}
SOURCE_EXT = {".java", ".ts", ".dart", ".js", ".kt", ".py", ".sh"}
MINIFIED   = re.compile(r'(\.min\.|vfs_fonts|pdfmake|canvasjs|bundle\.|-[0-9a-f]{16,}\.js$)')


def in_scope(scope, path):
    """Does this rule's shape mean a credential in this kind of file?"""
    ext = os.path.splitext(path)[1].lower()
    if MINIFIED.search(path) and scope != "any":
        return False
    if scope == "any":
        return not MINIFIED.search(path) or True
    if scope == "config":
        return ext in CONFIG_EXT
    if scope == "source":
        return ext in SOURCE_EXT
    if scope == "config+source":
        return ext in CONFIG_EXT or ext in SOURCE_EXT
    return True


# A value that is obviously not a credential. Kept deliberately short: it is
# better to look at a false positive than to teach the scanner to stay quiet.
PLACEHOLDER = re.compile(r'(?i)^(\$\{.*\}|changeme|change-me|dummy|example|placeholder|your[-_]?\w+|xxx+|none|null|todo|test|password|secret|<[^>]+>|\*+)$')

SKIP_DIRS = {".git", "node_modules", "target", "build", ".gradle", ".dart_tool",
             ".angular", "dist", "coverage", ".idea", ".vscode", "venv", "__pycache__"}
SKIP_EXT  = {".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".ico", ".pdf", ".zip",
             ".tgz", ".gz", ".jar", ".war", ".class", ".woff", ".woff2", ".ttf", ".eot",
             ".mp4", ".mp3", ".lock", ".dump"}
# Built bundles are scanned even though dist/ is skipped as a source folder:
# what ships to the browser is exactly what matters.
BUNDLE = re.compile(r'\.(js|css|map)$')


def fingerprint(value):
    return hashlib.sha256(value.encode("utf-8", "replace")).hexdigest()[:10]


def self_describes_as_fake(value):
    """A real key is random; a stand-in usually says what it is.

    The test harnesses use keys like base64("demo-only-secret-for-the-local-
    kilakitu-demo-01"), which have exactly the shape of a real signing key. So
    decode it: if what comes back is readable English announcing itself as a
    demo, it is a demo. Flagging these every run is what teaches a reader to
    stop reading the report."""
    import base64, binascii
    candidates = [value]
    try:
        pad = "=" * (-len(value) % 4)
        candidates.append(base64.b64decode(value + pad, validate=False).decode("ascii"))
    except (binascii.Error, UnicodeDecodeError, ValueError):
        pass
    for text in candidates:
        low = text.lower()
        if any(w in low for w in ("demo-only", "test-only", "example-only",
                                  "not-a-real", "dummy", "placeholder", "changeme")):
            return True
    return False


def looks_real(value):
    v = value.strip().strip('"\'')
    if not v or PLACEHOLDER.match(v):
        return False
    if "${" in v or "{{" in v:          # an unresolved template, not a value
        return False
    if self_describes_as_fake(v):
        return False
    return True


# Values under src/test are fixtures - an H2 database as "sa" with no password
# and a JWT key that is the word "test" in base64. Reporting them beside a real
# production key trains the reader to skim, which is how the real one gets
# missed. They are listed separately instead.
# A backup of the live server's own config. It is MEANT to hold secrets, it
# lives outside every git repository, and nothing ships from it. Listing it is
# useful; refusing to build because of it is not.
BACKUP_PATH = re.compile(r'(^|/)deploy-notes/')

# Google and Firebase CLIENT keys (AIza..., the firebaseio/firebasedatabase
# URLs) are published deliberately: they identify the project to the browser or
# the handset and every web app ships one in its HTML. What protects Firebase
# data is its security rules, not the secrecy of this string. Flagging them as
# critical trains the reader to skim past the line that matters.
PUBLIC_BY_DESIGN = ("Google / Firebase API key", "Firebase database URL")

TEST_PATH = re.compile(r'(^|/)(src/test|test/resources|__tests__|\.spec\.)')
# .staging holds tarballs this toolchain makes to move files around; it is not
# part of any repository and nothing is built or shipped from it.
IGNORE_PATH = re.compile(r'(^|/)\.staging/')


def scan_text(text, where, out, path=None):
    path = path or where
    if IGNORE_PATH.search(path):
        return
    demote = bool(TEST_PATH.search(path))
    backup = bool(BACKUP_PATH.search(path))
    for name, pattern, sev, scope in RULES:
        # Order matters: a finding is only one of these, and the first that
        # applies wins.
        if demote:
            sev = "test-fixture"
        elif name in PUBLIC_BY_DESIGN:
            sev = "public-key"
        elif backup:
            sev = "local-backup"
        if not in_scope(scope, path):
            continue
        for m in pattern.finditer(text):
            # A run of base64 inside a minified library is minification, not a key.
            line_start = text.rfind("\n", 0, m.start()) + 1
            line_end = text.find("\n", m.end())
            if line_end == -1:
                line_end = len(text)
            if line_end - line_start > 800 and scope != "config":
                continue
            value = m.group(len(m.groups())) if m.groups() else m.group(0)
            if not looks_real(value):
                continue
            line = text.count("\n", 0, m.start()) + 1
            out.append((sev, name, where, line, fingerprint(value), len(value)))


def scan_working_tree(root, out):
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        for fn in filenames:
            if os.path.splitext(fn)[1].lower() in SKIP_EXT:
                continue
            path = os.path.join(dirpath, fn)
            try:
                if os.path.getsize(path) > 2_000_000:
                    continue
                with open(path, "r", encoding="utf-8", errors="ignore") as fh:
                    rel = os.path.relpath(path, root)
                    scan_text(fh.read(), rel, out, rel)
            except OSError:
                pass


def scan_bundles(root, out):
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if d not in (SKIP_DIRS - {"dist"})]
        if os.path.basename(dirpath) not in ("dist",) and "/dist/" not in dirpath + "/":
            continue
        for fn in filenames:
            if not BUNDLE.search(fn):
                continue
            path = os.path.join(dirpath, fn)
            try:
                with open(path, "r", encoding="utf-8", errors="ignore") as fh:
                    rel = os.path.relpath(path, root)
                    scan_text(fh.read(), "SHIPPED: " + rel, out, rel)
            except OSError:
                pass


def scan_history(repo, out):
    """Every blob git still holds, not just the current checkout."""
    try:
        revs = subprocess.run(["git", "-C", repo, "rev-list", "--all"],
                              capture_output=True, text=True, timeout=120)
        if revs.returncode != 0 or not revs.stdout.strip():
            return
        blobs = subprocess.run(
            ["git", "-C", repo, "rev-list", "--objects", "--all"],
            capture_output=True, text=True, timeout=180).stdout.splitlines()
    except (subprocess.TimeoutExpired, OSError):
        return
    seen = set()
    for entry in blobs:
        parts = entry.split(" ", 1)
        if len(parts) != 2:
            continue
        sha, path = parts
        if os.path.splitext(path)[1].lower() in SKIP_EXT:
            continue
        if not re.search(r'\.(yml|yaml|properties|json|ts|js|java|dart|env|xml|sh|md|txt|conf)$', path):
            continue
        if sha in seen:
            continue
        seen.add(sha)
        try:
            blob = subprocess.run(["git", "-C", repo, "cat-file", "-p", sha],
                                  capture_output=True, timeout=30)
            if blob.returncode != 0 or len(blob.stdout) > 2_000_000:
                continue
            scan_text(blob.stdout.decode("utf-8", "ignore"),
                      "HISTORY %s:%s" % (os.path.basename(repo), path), out, path)
        except (subprocess.TimeoutExpired, OSError):
            continue


def scan_staged(out):
    """Only the file contents git has been asked to commit."""
    names = subprocess.run(["git", "diff", "--cached", "--name-only", "--diff-filter=ACM"],
                           capture_output=True, text=True).stdout.split("\n")
    for path in [n for n in names if n.strip()]:
        if os.path.splitext(path)[1].lower() in SKIP_EXT:
            continue
        blob = subprocess.run(["git", "show", ":" + path], capture_output=True)
        if blob.returncode != 0 or len(blob.stdout) > 2_000_000:
            continue
        scan_text(blob.stdout.decode("utf-8", "ignore"), "STAGED " + path, out, path)


def main():
    if "--staged" in sys.argv:
        out = []
        scan_staged(out)
        # Match the full-scan policy below: a public-by-design client key
        # (AIza..., firebase URLs), a local backup, or a test fixture is a real
        # sighting but not a secret to refuse a commit over. Only critical/high
        # findings — actual server secrets — stop the commit.
        real = [f for f in out if f[0] not in ("test-fixture", "public-key", "local-backup")]
        if not real:
            return 0
        print("\nCOMMIT REFUSED - a credential is in the staged changes:\n")
        seen = set()
        for sev, name, where, line, fp, n in real:
            if (where, fp) in seen:
                continue
            seen.add((where, fp))
            print("  [%s] %s\n      %s line %d  (%d chars, fingerprint %s)" % (sev, name, where, line, n, fp))
        print("""
A secret committed once is in the repository forever - deleting it later does
not remove it from history, and this project has already lost every production
credential that way.

  Fix it:      replace the value with ${SOME_ENV_VAR} and put the real one in
               /etc/kilakitu/engine.env on the server
  Test data:   name it so it says so - "demo-only-..." or "test-only-..." are
               recognised and allowed through
  Override:    git commit --no-verify   (and then rotate the credential)
""")
        return 1

    root = os.path.abspath(sys.argv[1] if len(sys.argv) > 1
                           else os.path.join(os.path.dirname(__file__), "..", ".."))
    out = []
    scan_working_tree(root, out)
    scan_bundles(root, out)
    for name in sorted(os.listdir(root)):
        repo = os.path.join(root, name)
        if os.path.isdir(os.path.join(repo, ".git")):
            scan_history(repo, out)

    # One line per distinct value per place, worst first.
    order = {"critical": 0, "high": 1, "local-backup": 2, "public-key": 3, "test-fixture": 4}
    uniq, seen = [], set()
    for f in sorted(out, key=lambda r: (order.get(r[0], 9), r[2], r[3])):
        key = (f[2], f[4])
        if key in seen:
            continue
        seen.add(key)
        uniq.append(f)

    # Three kinds that are real sightings but not reasons to stop a release.
    aside    = [f for f in uniq if f[0] in ("test-fixture", "local-backup", "public-key")]
    uniq     = [f for f in uniq if f[0] not in ("test-fixture", "local-backup", "public-key")]
    fixtures = aside
    live = [f for f in uniq if not f[2].startswith("HISTORY")]
    hist = [f for f in uniq if f[2].startswith("HISTORY")]

    def show(title, rows):
        print("\n=== %s: %d ===" % (title, len(rows)))
        for sev, name, where, line, fp, n in rows:
            print("  [%-8s] %-38s %s:%d  (%d chars, fingerprint %s)" % (sev, name, where, line, n, fp))

    show("IN FILES AS THEY STAND NOW", live)
    show("ONLY IN GIT HISTORY", hist)
    if fixtures:
        show("NOT BLOCKING (real sightings, but none is a leak to fix before release)", fixtures)
        print("  local-backup  = your own copy of the live server config; never committed, never shipped")
        print("  public-key    = a client key published on purpose; Firebase rules are what protect the data")
        print("  test-fixture  = an H2 database and a code that spells 'test' in base64")

    print("\nFingerprints are a one-way hash: the same fingerprint in two places is")
    print("the same credential. No value is ever printed by this scanner.")
    if live:
        print("\nRESULT: a credential is readable in a working file or a shipped bundle.")
        return 1
    if hist:
        print("\nRESULT: nothing live, but git still holds credentials. Rotate them -")
        print("        editing history does not help once a repository has been cloned.")
        return 2
    print("\nRESULT: clean.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
