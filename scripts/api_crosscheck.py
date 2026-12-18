#!/usr/bin/env python3
"""Every API path the clients call, against every path the engine serves.

WHY THIS EXISTS
A storefront that calls /api/kilakitu/v1/product/findall when the engine serves
/findAll compiles, passes its unit tests, and fails only in a real browser for a
real customer. Nothing in either codebase knows about the other, so nothing
checks the join between them. This does.

    python3 api_crosscheck.py <platform-root>
"""
import os, re, sys

API_PREFIX = "/api/"

# Paths under /api/ that nginx answers itself and the engine never sees. They
# are real and they work, but no controller will ever declare them, so without
# this list they read as missing for ever.
SERVED_BY_NGINX = (
    "/api/kilakitu/v1/media",     # product photos, from /var/lib/kilakitu/uploads
)

# ---- engine side ---------------------------------------------------------

# Spring accepts several spellings of the same thing:
#     @PostMapping("/a")
#     @PostMapping({"/a", "/b"})
#     @RequestMapping(value = {"/a"}, method = POST)
# An earlier version of this file read only the first, and reported the two
# endpoints written in the braced form as missing - which is exactly the kind
# of false alarm that gets a checking tool ignored. Take the whole annotation
# and pull out every quoted string in it.
CLASS_MAP   = re.compile(r'@RequestMapping\s*\(([^)]*)\)')
METHOD_MAP  = re.compile(r'@(Get|Post|Put|Patch|Delete|Request)Mapping\s*\(([^)]*)\)')
BARE_MAP    = re.compile(r'@(Get|Post|Put|Patch|Delete)Mapping\s*(?=[\r\n])')
QUOTED      = re.compile(r'"([^"]*)"')


# Paths Spring Security's own filters answer before any controller is reached -
# logout is the one that matters. They work (proved by calling them), but they
# are declared in SecurityConfiguration, not as @PostMapping, so reading only
# controllers reports them missing for ever. Read them from the config instead
# of hardcoding, so a path that moves is still found.
SECURITY_MATCHER = re.compile(r'AntPathRequestMatcher\s*\(\s*"([^"]+)"')


def filter_endpoints(root):
    """{path: {verbs}} for paths handled by a Spring Security filter."""
    cfg = os.path.join(root, "kilakituengine", "src", "main", "java", "com",
                       "nawiri", "rentpesa", "engine", "security",
                       "SecurityConfiguration.java")
    found = {}
    if not os.path.isfile(cfg):
        return found
    with open(cfg, encoding="utf-8", errors="ignore") as fh:
        text = fh.read()
    start = text.find(".logout(")
    if start == -1:
        return found
    # Stop at the end of the logout(...) call rather than scanning the whole
    # file, so permitAll() matchers are not mistaken for served endpoints.
    depth, end = 0, len(text)
    for i in range(start + len(".logout"), len(text)):
        if text[i] == "(":
            depth += 1
        elif text[i] == ")":
            depth -= 1
            if depth == 0:
                end = i
                break
    for path in SECURITY_MATCHER.findall(text[start:end]):
        if path.startswith(API_PREFIX):
            found.setdefault(path.rstrip("/"), set()).add("POST")
    return found


def engine_endpoints(root):
    """{path: {verbs}} for every controller the engine exposes."""
    found = {}
    ctrl_dir = os.path.join(root, "kilakituengine", "src", "main", "java")
    for dirpath, _, files in os.walk(ctrl_dir):
        for fn in files:
            if not fn.endswith(".java"):
                continue
            src = open(os.path.join(dirpath, fn), encoding="utf-8", errors="ignore").read()
            if "@RestController" not in src and "@Controller" not in src:
                continue
            base = ""
            m = CLASS_MAP.search(src)
            if m:
                paths = QUOTED.findall(m.group(1))
                # A class-level mapping may list several; the first is the base.
                base = paths[0] if paths else ""
            def record(verb, sub):
                path = (base.rstrip("/") + "/" + sub.lstrip("/")).rstrip("/") or "/"
                found.setdefault(re.sub(r'/+', '/', path), set()).add(
                    "ANY" if verb == "REQUEST" else verb)
            for mm in METHOD_MAP.finditer(src):
                verb = mm.group(1).upper()
                subs = [q for q in QUOTED.findall(mm.group(2)) if q.startswith("/") or q == ""]
                if not subs:
                    # @GetMapping(produces = ...) with no path: the class base itself.
                    record(verb, "")
                for sub in subs:
                    record(verb, sub)
            # @GetMapping with no parentheses at all also means the class base.
            for bm in BARE_MAP.finditer(src):
                record(bm.group(1).upper(), "")
    for path, verbs in filter_endpoints(root).items():
        found.setdefault(path, set()).update(verbs)
    return found


# ---- client side ---------------------------------------------------------

# Angular builds URLs as this.url+"/api/..."+something; Flutter as
# '$base/api/...'. Both end up as a string literal containing /api/, which is
# what is matched here - the dynamic tail is cut at the first interpolation.
CLIENT_URL = re.compile(r'["\']((?:https?://[^"\']*?)?/api/[^"\'`\s]*)["\']')
FLUTTER_URL = re.compile(r'["\']((?:\$\{?\w+\}?)?/api/[^"\'`\s]*)["\']')


def client_calls(root, folder, exts):
    """{path: [files]} for every API URL a client builds."""
    calls = {}
    base = os.path.join(root, folder)
    for dirpath, dirnames, files in os.walk(base):
        dirnames[:] = [d for d in dirnames
                       if d not in ("node_modules", "dist", ".git", "build", ".dart_tool", ".angular")]
        for fn in files:
            if not fn.endswith(exts):
                continue
            path = os.path.join(dirpath, fn)
            try:
                src = open(path, encoding="utf-8", errors="ignore").read()
            except OSError:
                continue
            for pattern in (CLIENT_URL, FLUTTER_URL):
                for m in pattern.finditer(src):
                    url = m.group(1)
                    i = url.find(API_PREFIX)
                    if i < 0:
                        continue
                    url = url[i:]
                    # Cut query strings and interpolated tails - the path is what matters.
                    url = re.split(r'[?#]', url)[0]
                    url = re.split(r'\$\{|\$|\+|`', url)[0].rstrip("/")
                    if url:
                        calls.setdefault(url, set()).add(os.path.relpath(path, base))
    return calls


def matches(call, served):
    """A call matches a served path, allowing for {pathVariable} segments."""
    if any(call == n or call.startswith(n + "/") for n in SERVED_BY_NGINX):
        return True
    if call in served:
        return True
    cparts = call.strip("/").split("/")
    for path in served:
        pparts = path.strip("/").split("/")
        if len(pparts) != len(cparts):
            continue
        if all(p.startswith("{") or p == c for p, c in zip(pparts, cparts)):
            return True
    # A call that is a prefix of a served path is a base URL the client appends to.
    for path in served:
        if path.startswith(call.rstrip("/") + "/"):
            return True
    return False


def main():
    root = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else ".")
    served = engine_endpoints(root)
    print("Engine serves %d distinct paths.\n" % len(served))

    clients = [
        ("storefront", "kilakituweb/src", (".ts",)),
        ("admin",      "kilakituadmin/src", (".ts",)),
        ("mobile app", "kilakitumobile/lib", (".dart",)),
    ]
    total_bad = 0
    for label, folder, exts in clients:
        if not os.path.isdir(os.path.join(root, folder)):
            print("=== %s: folder not found, skipped ===\n" % label)
            continue
        calls = client_calls(root, folder, exts)
        bad = {c: f for c, f in calls.items() if not matches(c, served)}
        print("=== %s: %d API paths called, %d with no matching endpoint ===" % (label, len(calls), len(bad)))
        for call in sorted(bad):
            print("  MISSING  %s" % call)
            for f in sorted(bad[call])[:2]:
                print("           called from %s" % f)
        if not bad:
            print("  every path the %s calls exists in the engine" % label)
        print()
        total_bad += len(bad)

    return 1 if total_bad else 0


if __name__ == "__main__":
    sys.exit(main())
