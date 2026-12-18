#!/usr/bin/env python3
"""Call every endpoint the storefront, admin and phone app rely on, and say
which ones actually answer.

    python3 scripts/wire_check.py                       # against the demo engine
    python3 scripts/wire_check.py --base https://www.kilakitu.co.ke
    python3 scripts/wire_check.py --token eyJhbGci...   # also check staff endpoints

WHY THIS EXISTS, ALONGSIDE api_crosscheck.py
That one reads the source and proves a path the clients call exists somewhere in
the engine. It cannot tell whether the engine starts, whether the database is
reachable, whether a rule in SecurityConfiguration quietly refuses the request,
or whether nginx sends it to the right place. This one asks the running system
and believes only the answer.

GETTING A TOKEN
Sign in to the admin, open the browser console and run:
    JSON.parse(localStorage.getItem('user')).token
Paste it after --token. It expires; that is fine, it is only used here.
"""
import argparse, json, os, sys, urllib.error, urllib.request

PUBLIC, STAFF = "public", "staff"

# (method, path, who needs it, what a healthy answer looks like)
CHECKS = [
    ("GET", "/actuator/health",                         PUBLIC, "the engine is up at all"),
    ("GET", "/api/kilakitu/v1/product/findAll",          PUBLIC, "storefront catalogue"),
    ("GET", "/api/kilakitu/v1/product/findAllApproved?page=0&size=5", PUBLIC, "phone app catalogue"),
    ("GET", "/api/kilakitu/v1/productcategory/findAll",  PUBLIC, "category menu"),
    ("GET", "/api/kilakitu/v1/classification/findAll",   PUBLIC, "collections on the home page"),
    ("GET", "/api/kilakitu/v1/delivery/zones",           PUBLIC, "delivery choices at checkout"),
    ("GET", "/api/kilakitu/v1/utils/findAllLandingPageContent", PUBLIC, "home page content"),
    ("GET", "/api/kilakitu/v1/review/summary?productId=1", PUBLIC, "star rating on a product"),
    ("GET", "/api/kilakitu/v1/cart",                     PUBLIC, "guest cart"),

    ("GET", "/api/kilakitu/v1/metrics/shop",             STAFF,  "the admin dashboard"),
    ("GET", "/api/kilakitu/v1/settings",                 STAFF,  "the settings page"),
    ("GET", "/api/kilakitu/v1/payment/findAll",          STAFF,  "the payments page"),
    ("GET", "/api/kilakitu/v1/delivery/zones/manage",    STAFF,  "editing delivery prices"),
    ("GET", "/api/kilakitu/v1/order/findAll",            STAFF,  "the orders page"),
    ("GET", "/api/kilakitu/v1/order/fulfilmentstatuses", STAFF,  "the order stages list"),
    ("GET", "/api/kilakitu/v1/review/findAll",           STAFF,  "review moderation"),
    ("GET", "/api/kilakitu/v1/metrics/adminmetrics",     STAFF,  "the older metrics call"),
]

# These must NOT be reachable without signing in. A pass here means the engine
# refused, which is the point.
MUST_REFUSE = [
    ("GET", "/api/kilakitu/v1/metrics/shop",          "shop figures incl. revenue"),
    ("GET", "/api/kilakitu/v1/settings",              "shop settings"),
    ("GET", "/api/kilakitu/v1/payment/findAll",       "everyone's payments"),
    ("GET", "/api/kilakitu/v1/delivery/zones/manage", "delivery prices"),
    ("POST", "/api/kilakitu/v1/delivery/zones/manage", "creating a delivery zone"),
]


def call(base, method, path, token=None, timeout=20):
    req = urllib.request.Request(base.rstrip("/") + path, method=method)
    req.add_header("Accept", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    if method in ("POST", "PUT"):
        req.add_header("Content-Type", "application/json")
        req.data = b"{}"
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, r.read(400_000)
    except urllib.error.HTTPError as e:
        return e.code, e.read(2_000)
    except Exception as e:                      # refused, DNS, timeout
        return 0, str(e).encode()


def describe(body):
    """A count is more useful than a status code: 200 with an empty list is a
    different problem from 200 with the catalogue in it."""
    try:
        data = json.loads(body.decode("utf-8", "ignore"))
    except Exception:
        return ""
    if isinstance(data, list):
        return "%d item%s" % (len(data), "" if len(data) == 1 else "s")
    if isinstance(data, dict):
        for key in ("content", "recentOrders", "topCustomers"):
            if isinstance(data.get(key), list):
                return "%d %s" % (len(data[key]), key)
        return "%d field%s" % (len(data), "" if len(data) == 1 else "s")
    return ""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://localhost:8085")
    ap.add_argument("--token", default=None)
    args = ap.parse_args()

    print("Checking %s\n" % args.base)
    status, _ = call(args.base, "GET", "/actuator/health")
    if status == 0:
        # An absolute path, worked out from where this file actually is. A
        # relative one only works if you happen to be standing in the engine
        # folder, and printing it from a script you just ran from somewhere
        # else is how people end up chasing "no such file or directory".
        demo = os.path.join(os.path.dirname(os.path.abspath(__file__)), "demo.py")
        print("  The engine is not answering at all. Start it first:")
        print("    python3 %s --only engine" % demo)
        print("  or everything at once:")
        print("    python3 %s" % demo)
        return 1

    bad = 0
    print("=== what customers need ===")
    for method, path, who, why in CHECKS:
        if who != PUBLIC:
            continue
        code, body = call(args.base, method, path)
        ok = 200 <= code < 300
        bad += 0 if ok else 1
        print("  %-4s %-52s %-4s %-12s %s" % (method, path[:52], code, describe(body), why))

    print("\n=== what staff need ===")
    if not args.token:
        print("  skipped - no --token given. These need a signed-in staff account.")
    else:
        for method, path, who, why in CHECKS:
            if who != STAFF:
                continue
            code, body = call(args.base, method, path, args.token)
            ok = 200 <= code < 300
            bad += 0 if ok else 1
            print("  %-4s %-52s %-4s %-12s %s" % (method, path[:52], code, describe(body), why))

    print("\n=== must be refused when nobody is signed in ===")
    for method, path, what in MUST_REFUSE:
        code, _ = call(args.base, method, path)
        refused = code in (401, 403)
        if not refused:
            bad += 1
        print("  %-4s %-52s %-4s %s" % (method, path[:52], code,
              "refused, correct" if refused else "*** REACHABLE WITHOUT SIGNING IN: " + what))

    print()
    if bad:
        print("%d check(s) did not come back as expected." % bad)
        return 1
    print("Everything the three clients rely on is answering, and nothing staff-only is open.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
