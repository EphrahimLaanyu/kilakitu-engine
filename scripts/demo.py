#!/usr/bin/env python3
"""
KilaKitu DEMO MODE - the new marketplace running on this Mac, to click through.

    python3 scripts/demo.py            # start everything (keeps demo data between runs)
    python3 scripts/demo.py --reset    # start everything from an empty demo shop
    python3 scripts/demo.py --no-story # without the demo accounts, deals and promo codes

Or one part per terminal window (start them in this order):
    python3 scripts/demo.py --only phone     # fake phone        http://localhost:18099
    python3 scripts/demo.py --only engine    # the engine (API)  http://localhost:8085
    python3 scripts/demo.py --only shop      # storefront        http://localhost:4201
    python3 scripts/demo.py --only admin     # admin             http://localhost:4300

Opens:
    Shop         http://localhost:4201
    Admin        http://localhost:4300
    Fake phone   http://localhost:18099   <- M-Pesa prompts and SMS land here

Nothing real happens: M-Pesa and SMS go to the fake phone, the database is a
separate local one (kilakitu_demo). Stop everything with Ctrl+C.

Nothing leaves this Mac. The cart used to live in Firebase - and in the
development build that meant the real KilaKitu project - but V5 moved it into
this database, so a demo cart now stays here with everything else.
"""
import getpass
import html
import json
import os
import shutil
import signal
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
ENGINE_DIR = os.path.dirname(HERE)
ROOT = os.path.dirname(ENGINE_DIR)
DB = "kilakitu_demo"
ENGINE_PORT = 8085            # what the web/admin dev proxies expect
PHONE_PORT = 18099
API = f"http://localhost:{ENGINE_PORT}/api/kilakitu/v1"
DEMO_HOME = os.path.expanduser("~/kilakitu-demo")
UPLOADS = os.path.join(DEMO_HOME, "uploads")
ADMIN_EMAIL, ADMIN_PHONE, ADMIN_PASSWORD = "admin@demo.kilakitu", "0700000001", "Demo-Admin-2026!"
LOGS = os.path.join(DEMO_HOME, "logs")


# ------------------------------------------------------------ the fake phone
class Phone:
    lock = threading.Lock()
    prompts = []     # {id, phone, amount, account, state}
    sms = []         # {to, text, at}
    results = {}     # checkout id -> "success" | "fail"
    counter = 0


def post_json(url, body):
    req = urllib.request.Request(url, data=json.dumps(body).encode(), method="POST",
                                 headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=15) as r:
            return r.status
    except urllib.error.HTTPError as e:
        return e.code
    except Exception:
        return 0


PAGE = """<!doctype html><html><head><meta charset=utf-8>
<meta name=viewport content="width=device-width,initial-scale=1"><title>Fake phone</title>
<meta http-equiv=refresh content="3">
<style>
body{font-family:-apple-system,Segoe UI,sans-serif;background:#1d2330;margin:0;padding:24px;color:#e8ecf3}
.phone{max-width:420px;margin:auto;background:#0f131b;border-radius:28px;padding:22px 18px;box-shadow:0 10px 40px #0008}
h1{font-size:15px;color:#9aa4b5;margin:0 0 14px;text-align:center;font-weight:500}
h2{font-size:13px;text-transform:uppercase;letter-spacing:.06em;color:#7f8aa0;margin:22px 0 8px}
.card{background:#1a2130;border-radius:14px;padding:14px;margin-bottom:10px}
.mpesa{border-left:4px solid #3dbb4f}.amt{font-size:22px;font-weight:600}.muted{color:#8d97aa;font-size:13px}
button{border:0;border-radius:10px;padding:10px 16px;font-size:15px;cursor:pointer;margin:10px 8px 0 0}
.ok{background:#3dbb4f;color:#fff}.no{background:#3a4254;color:#fff}
.done-success{opacity:.55;border-left-color:#3dbb4f}.done-fail{opacity:.55;border-left-color:#d9534f}
.sms{white-space:pre-wrap;font-size:14px}
input{width:100%;box-sizing:border-box;padding:9px;border-radius:8px;border:1px solid #333b4c;background:#10141d;color:#fff;margin-top:6px}
</style></head><body><div class=phone>
<h1>Fake phone - nothing here is real money</h1>
<h2>M-Pesa prompts</h2>{prompts}
<h2>Text messages</h2>{sms}
<h2>Pay by paybill instead</h2>
<form class=card method=post action="/paybill">
<div class=muted>Account number (the order's paybill reference) and amount</div>
<input name=account placeholder="e.g. A1B2C3"><input name=amount placeholder="KES">
<button class=ok>Send payment</button></form>
</div></body></html>"""


class PhoneHandler(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def _send(self, body, status=200, ctype="application/json"):
        data = body.encode() if isinstance(body, str) else body
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _redirect(self):
        self.send_response(303)
        self.send_header("Location", "/")
        self.end_headers()

    def do_GET(self):
        if self.path.startswith("/oauth"):
            return self._send(json.dumps({"access_token": "demo", "expires_in": "3599"}))
        with Phone.lock:
            prompts = "".join(
                f'<div class="card mpesa {"done-" + p["state"] if p["state"] != "waiting" else ""}">'
                f'<div class=muted>Pay KILAKITU &middot; account {html.escape(p["account"] or "")}</div>'
                f'<div class=amt>KES {p["amount"]:,}</div><div class=muted>to {html.escape(p["phone"])}</div>'
                + (f'<form method=post action="/answer"><input type=hidden name=id value="{p["id"]}">'
                   f'<button class=ok name=a value=ok>Enter PIN &amp; pay</button>'
                   f'<button class=no name=a value=no>Cancel</button></form>'
                   if p["state"] == "waiting" else
                   f'<div class=muted>{"Paid" if p["state"] == "success" else "Cancelled"}</div>')
                + '</div>' for p in reversed(Phone.prompts[-15:])) or '<div class="card muted">No prompts yet. Check out in the shop.</div>'
            sms = "".join(f'<div class=card><div class=muted>to {html.escape(m["to"])} &middot; {m["at"]}</div>'
                          f'<div class=sms>{html.escape(m["text"])}</div></div>'
                          for m in reversed(Phone.sms[-15:])) or '<div class="card muted">No messages yet.</div>'
        self._send(PAGE.replace("{prompts}", prompts).replace("{sms}", sms), ctype="text/html; charset=utf-8")

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length)
        if self.path.startswith("/stk"):
            req = json.loads(raw or b"{}")
            with Phone.lock:
                Phone.counter += 1
                cid = f"ws_CO_DEMO_{int(time.time())}_{Phone.counter}"
                Phone.prompts.append({"id": cid, "phone": str(req.get("PhoneNumber", "")),
                                      "amount": int(float(req.get("Amount", 0))),
                                      "account": req.get("AccountReference"), "state": "waiting"})
            return self._send(json.dumps({"ResponseCode": "0", "ResponseDescription": "Success. Request accepted",
                                          "MerchantRequestID": "m" + cid, "CheckoutRequestID": cid,
                                          "CustomerMessage": "ok"}))
        if self.path.startswith("/query"):
            cid = json.loads(raw or b"{}").get("CheckoutRequestID")
            result = Phone.results.get(cid)
            if result is None:
                return self._send(json.dumps({"errorCode": "500.001.1001",
                                              "errorMessage": "The transaction is being processed"}), 500)
            if result == "success":
                return self._send(json.dumps({"ResultCode": "0", "ResultDesc": "The service request is processed successfully."}))
            return self._send(json.dumps({"ResultCode": "1032", "ResultDesc": "Request cancelled by user"}))
        if self.path.startswith("/sms"):
            req = json.loads(raw or b"{}")
            with Phone.lock:
                Phone.sms.append({"to": str(req.get("phone", "")), "text": str(req.get("message", "")),
                                  "at": time.strftime("%H:%M:%S")})
            return self._send(json.dumps({"status": True}))
        form = dict(urllib.parse.parse_qsl(raw.decode()))
        if self.path.startswith("/answer"):
            cid, ok = form.get("id"), form.get("a") == "ok"
            with Phone.lock:
                for p in Phone.prompts:
                    if p["id"] == cid and p["state"] == "waiting":
                        p["state"] = "success" if ok else "fail"
                        Phone.results[cid] = p["state"]
            # What Safaricom does next: tell the shop. The shop then checks back
            # with "Safaricom" (this fake phone) before believing it.
            item = [{"Name": "Amount", "Value": 1}, {"Name": "MpesaReceiptNumber", "Value": "DEMO" + cid[-6:]},
                    {"Name": "TransactionDate", "Value": int(time.strftime("%Y%m%d%H%M%S"))}]
            post_json(f"{API}/mps/expresscallback", {"Body": {"stkCallback": {
                "MerchantRequestID": "m" + cid, "CheckoutRequestID": cid, "ResultCode": "0" if ok else "1032",
                "ResultDesc": "ok" if ok else "Request cancelled by user", "CallbackMetadata": {"Item": item}}}})
            return self._redirect()
        if self.path.startswith("/paybill"):
            post_json(f"{API}/mps/c2b/confirmation", {
                "TransactionType": "Pay Bill", "TransID": f"DEMOPB{int(time.time())}", "TransTime": time.strftime("%Y%m%d%H%M%S"),
                "TransAmount": form.get("amount", "0") or "0", "BusinessShortCode": "174379",
                "BillRefNumber": form.get("account", ""), "OrgAccountBalance": "0", "MSISDN": "254700000000",
                "FirstName": "Demo"})
            return self._redirect()
        self._send(json.dumps({"ResultCode": 0, "ResultDesc": "Accepted"}))


# --------------------------------------------------------------- helpers
def psql(sql, db=DB):
    out = subprocess.run(["psql", "-d", db, "-Atc", sql], capture_output=True, text=True)
    if out.returncode != 0:
        raise RuntimeError(out.stderr.strip())
    return out.stdout.strip()


def healthy():
    try:
        with urllib.request.urlopen(f"http://localhost:{ENGINE_PORT}/actuator/health", timeout=3) as r:
            return r.status == 200
    except Exception:
        return False


def port_open(port):
    try:
        with urllib.request.urlopen(f"http://localhost:{port}/", timeout=3):
            return True
    except urllib.error.HTTPError:
        return True
    except Exception:
        return False


def wait(fn, seconds, label):
    end = time.time() + seconds
    while time.time() < end:
        if fn():
            return True
        time.sleep(3)
        print(f"  … still starting {label}", flush=True) if int(time.time()) % 30 < 3 else None
    return False


DEMO_PRODUCTS = [
    # id, name, subcategory, cost, discount, qty, collection, photo
    (1, "Dell Latitude 5300 Laptop", "Laptops", 42000, 2000, 4, 2, "laptop"),
    (2, "HP ProDesk 600 G2 Desktop", "Computers", 28000, 0, 3, 3, "desktop"),
    (3, "Logitech H390 USB Headset", "Head Phones", 3500, 500, 6, 4, "headset"),
    (4, "Wireless Keyboard", "Accessories", 2200, 200, 8, 5, "keyboard"),
    (5, "2.4G Wireless Mouse", "Accessories", 900, 0, 10, 5, "mouse"),
    (6, "8-Port VGA Video Switch", "Accessories", 6500, 500, 2, 3, "vga-switch"),
    (7, "USB 3.0 to HDMI Adapter", "Accessories", 1800, 0, 1, 4, "usb-hdmi"),
    (8, "USB 3.0 Card Reader", "Accessories", 1200, 0, 5, 2, "card-reader"),
]


def seed():
    if psql("select count(*) from tbl_product") != "0":
        return
    print("Adding 8 demo products (real photos from the storefront's own files)…")
    photos = os.path.join(ROOT, "kilakituweb", "src", "assets", "img", "product-fallbacks")
    os.makedirs(UPLOADS, exist_ok=True)
    psql("insert into tbl_product_category (id,name,status) values (1,'Tech Gadgets',1) on conflict do nothing")
    for i, (sub, icon) in enumerate([("Laptops", "fa fa-laptop left"), ("Computers", "fa fa-desktop left"),
                                     ("Head Phones", "fa fa-headphones left"), ("Accessories", "fa fa-keyboard-o left"),
                                     ("Phones", "fa fa-mobile left")], start=1):
        psql(f"insert into tbl_product_subcategory2 (id,name,icon,priority,productcategoryfk,status) "
             f"values ({i},'{sub}','{icon}',{i},1,1) on conflict do nothing")
    for pid, name, sub, cost, disc, qty, coll, photo in DEMO_PRODUCTS:
        file = f"1790000000{pid:03d}_demo-{photo}.png"
        shutil.copyfile(os.path.join(photos, f"{photo}.png"), os.path.join(UPLOADS, file))
        psql("insert into tbl_product (id,name,category,subcategory,cost,discount,quantity,rating,status,weight,"
             "latitude,longitude,classificationfk,coverimage,brand,color,memory,storage,condition,description,about,"
             f"datecreated) values ({pid},'{name}','Tech Gadgets','{sub}',{cost},{disc},{qty},5,1,0,0.1,0.1,{coll},"
             f"'{file}','Demo','Black','Nil','Nil','New','{name} - demo product.',"
             "'Demo item / Not for sale',now())")
        for n in range(2):
            psql(f"insert into tbl_product_images (name, productfk) values ('{file}', {pid})")
    for t in ("tbl_product", "tbl_product_category", "tbl_product_subcategory2"):
        psql(f"select setval(pg_get_serial_sequence('{t}','id'), (select max(id) from {t}))")



# ------------------------------------------------------------ the demo story
# Everything a presenter needs already in place when the demo opens: a live
# flash deal counting down, one about to start, promo codes, a retailer waiting
# for approval, an approved retailer with a credit order waiting, a shopper
# watching a sold-out item, and pay on delivery switched off for one zone.
# Accounts are made through the real API (with the code the engine logs), so
# every rule the shop enforces applies to them too.
DEMO_PASSWORD = "Demo-Shop-2026!"
STORY_PEOPLE = {
    "njeri":   ("Njeri Wambui",  "njeri@demo.kilakitu",   "0711000101", "Njeri Phone Hub"),
    "otieno":  ("Otieno Ouma",   "otieno@demo.kilakitu",  "0711000102", "Otieno Electronics"),
    "achieng": ("Achieng Atieno", "achieng@demo.kilakitu", "0711000103", None),
}


def api(method, path, body=None, token=None):
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(API + path, data=data, method=method,
                                 headers={"Content-Type": "application/json",
                                          **({"Authorization": "Bearer " + token} if token else {})})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            text = r.read().decode() or "null"
            return r.status, json.loads(text) if text[:1] in "[{" else text
    except urllib.error.HTTPError as e:
        text = e.read().decode()
        try:
            return e.code, json.loads(text)
        except ValueError:
            return e.code, text


def iso_in(minutes):
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(time.time() + minutes * 60))


def sign_in(email, password):
    status, body = api("POST", "/auth/authenticate", {"email": email, "password": password})
    return body.get("access_token") if status == 200 and isinstance(body, dict) else None


def demo_account(name, email, phone):
    token = sign_in(email, DEMO_PASSWORD)
    if token:
        return token
    firstname, _, lastname = name.partition(" ")
    api("POST", "/auth/register", {"firstname": firstname, "lastname": lastname or firstname, "email": email,
                                   "phone": phone, "password": DEMO_PASSWORD,
                                   "cpassword": DEMO_PASSWORD, "role": "USER"})
    time.sleep(1.5)
    import re
    codes = re.findall(r"code is (\w+)", open(os.path.join(LOGS, "engine.log"), errors="ignore").read())
    if codes:
        api("POST", "/auth/verifyemail", {"email": email, "otp": codes[-1]})
    return sign_in(email, DEMO_PASSWORD)


def seed_story():
    staff = sign_in(ADMIN_EMAIL, ADMIN_PASSWORD)
    if not staff:
        print("  (could not sign in as the demo admin, so the demo story was skipped)")
        return
    status, promos = api("GET", "/promo/admin", token=staff)
    first_time = not any(p.get("code") == "KARIBU10" for p in (promos if isinstance(promos, list) else []))
    if first_time:
        print("Setting up the demo story (accounts, retailers, promo codes, zones)…")
        for pid, cost in ((1, 34000), (2, 23500), (3, 2400), (4, 1650), (5, 650), (6, 5200)):
            api("PUT", f"/retailer/admin/products/{pid}/wholesale", {"wholesaleCost": cost}, staff)
        tokens = {k: demo_account(n, e, ph) for k, (n, e, ph, _) in STORY_PEOPLE.items()}
        for key in ("njeri", "otieno"):
            if tokens.get(key):
                api("POST", "/retailer/apply", {"business": STORY_PEOPLE[key][3]}, tokens[key])
        _, pending = api("GET", "/retailer/admin/retailers?status=PENDING", token=staff)
        for r in pending if isinstance(pending, list) else []:
            if r.get("business") == STORY_PEOPLE["otieno"][3]:
                api("POST", f"/retailer/admin/retailers/{r['userId']}/approve", {"creditLimit": 150000}, staff)
        if tokens.get("otieno"):
            api("POST", "/retailer/orders", {"items": [{"productId": 2, "quantity": 1}, {"productId": 5, "quantity": 5},
                                                     {"productId": 4, "quantity": 3}]}, tokens["otieno"])
        api("POST", "/promo/admin", {"code": "KARIBU10", "description": "10% off your first order (up to KES 2,000)",
                                     "kind": "PERCENT", "amount": 10, "maxDiscount": 2000, "minSpend": 2000,
                                     "endsAt": iso_in(60 * 24 * 30), "maxUses": 100, "perPhoneLimit": 1}, staff)
        api("POST", "/promo/admin", {"code": "DEMO500", "description": "KES 500 off orders over KES 3,000",
                                     "kind": "FIXED", "amount": 500, "minSpend": 3000,
                                     "endsAt": iso_in(60 * 24 * 30), "maxUses": 5, "perPhoneLimit": 1}, staff)
        _, zones = api("GET", "/delivery/zones/manage", token=staff)
        for z in zones if isinstance(zones, list) else []:
            if z.get("code") == "countrywide":
                api("PUT", f"/delivery/zones/manage/{z['id']}", {"payondelivery": False}, staff)
        # A sold-out item with a watcher: restock it during the demo and the
        # watchlist texts the fake phone.
        psql("update tbl_product set quantity = 0 where id = 7")
        api("PUT", "/product/status?id=7&status=1", None, staff)
        if tokens.get("achieng"):
            api("POST", "/watchlist", {"productId": 7}, tokens["achieng"])
    # Deals are timed, so they are refreshed on every start.
    _, deals = api("GET", "/deal/admin?state=ALL", token=staff)
    deals = deals if isinstance(deals, list) else []
    live = lambda pid: any(d["productId"] == pid and d["state"] in ("LIVE", "UPCOMING") for d in deals)
    if not live(1):
        api("POST", "/deal/admin", {"productId": 1, "dealPrice": 34999, "endsAt": iso_in(180), "maxUnits": 3,
                                    "title": "Midnight flash sale"}, staff)
    if not live(3):
        api("POST", "/deal/admin", {"productId": 3, "dealPrice": 2499, "startsAt": iso_in(15), "endsAt": iso_in(180),
                                    "title": "Starts soon"}, staff)


def main():
    reset = "--reset" in sys.argv
    parts = {"phone", "engine", "shop", "admin"}
    if "--only" in sys.argv:
        i = sys.argv.index("--only")
        choice = sys.argv[i + 1] if i + 1 < len(sys.argv) else ""
        if choice not in parts:
            sys.exit("Use --only phone | engine | shop | admin")
        parts = {choice}
    if parts == {"shop"} or parts == {"admin"}:
        return run_frontend("kilakituweb" if parts == {"shop"} else "kilakituadmin",
                            4201 if parts == {"shop"} else 4300)
    if parts == {"phone"}:
        return run_phone_only()
    os.makedirs(LOGS, exist_ok=True)
    os.environ.setdefault("PGHOST", "localhost")
    # Homebrew's Postgres trusts the Mac's own user; set PGUSER/PGPASSWORD to override.
    os.environ.setdefault("PGUSER", getpass.getuser())
    os.environ.setdefault("PGPASSWORD", "")

    wanted = {"engine": ENGINE_PORT, "shop": 4201, "admin": 4300, "phone": PHONE_PORT}
    for part, port in wanted.items():
        if part in parts and port_open(port):
            what = {"engine": "the engine", "shop": "the shop", "admin": "the admin", "phone": "the fake phone"}[part]
            sys.exit(f"Port {port} ({what}) is already in use. Stop whatever is running there and try again.")

    exists = psql(f"select 1 from pg_database where datname='{DB}'", db="postgres") == "1"
    if reset and exists:
        psql(f"drop database {DB}", db="postgres")
        shutil.rmtree(UPLOADS, ignore_errors=True)
        exists = False
    if not exists:
        psql(f"create database {DB}", db="postgres")

    server = None
    if "phone" in parts:
        server = ThreadingHTTPServer(("127.0.0.1", PHONE_PORT), PhoneHandler)
        threading.Thread(target=server.serve_forever, daemon=True).start()
    elif not port_open(PHONE_PORT):
        print("Note: the fake phone is not running. Start it in another window with:  "
              "python3 scripts/demo.py --only phone   (M-Pesa prompts and texts need it)")

    phone = f"http://127.0.0.1:{PHONE_PORT}"
    env = dict(os.environ,
               DB_URL=f"jdbc:postgresql://localhost:5432/{DB}", DB_USERNAME=os.environ["PGUSER"],
               DB_PASSWORD=os.environ["PGPASSWORD"], SERVER_PORT=str(ENGINE_PORT),
               JWT_SECRET="ZGVtby1vbmx5LXNlY3JldC1mb3ItdGhlLWxvY2FsLWtpbGFraXR1LWRlbW8tMDEyMzQ1Njc4OQ==",
               MPESA_SHORTCODE="174379", MPESA_PASSKEY="demo", MPESA_CONSUMER_KEY="demo", MPESA_CONSUMER_SECRET="demo",
               MPESA_TOKEN_URL=phone + "/oauth", MPESA_STK_PUSH_URL=phone + "/stk", MPESA_STK_QUERY_URL=phone + "/query",
               MPESA_STK_CALLBACK_URL=f"http://localhost:{ENGINE_PORT}/api/kilakitu/v1/mps/expresscallback",
               SMS_TOKEN="demo", SMS_ENDPOINT=phone + "/sms", OTP_LOG_CODES="true",
               BOOTSTRAP_ADMIN_EMAIL=ADMIN_EMAIL, BOOTSTRAP_ADMIN_PHONE=ADMIN_PHONE, BOOTSTRAP_ADMIN_PASSWORD=ADMIN_PASSWORD,
               UPLOAD_PATH=UPLOADS, PRIVATE_UPLOAD_PATH=os.path.join(DEMO_HOME, "private"),
               C2B_CONFIRMATIONS_ENABLED="true",
               APP_PAYMENTS_RECONCILEINTERVALMS="10000", APP_PAYMENTS_RECONCILEMINAGEMS="20000",
               APP_PAYMENTS_RECONCILEBACKOFFMS="10000", APP_PAYMENTS_UNPAIDEXPIRYMINUTES="5")

    if java17_home():
        env["JAVA_HOME"] = java17_home()
    procs = []
    print("\nStarting the engine (first start builds it: a few minutes)…")
    procs.append(subprocess.Popen(["sh", "./mvnw", "-q", "clean", "spring-boot:run"], cwd=ENGINE_DIR, env=env,
                                  stdout=open(os.path.join(LOGS, "engine.log"), "w"), stderr=subprocess.STDOUT,
                                  start_new_session=True))
    if "shop" in parts:
        print("Starting the shop and the admin (they compile in the background)…")
    for repo, port in (("kilakituweb", 4201), ("kilakituadmin", 4300)):
        if (repo == "kilakituweb" and "shop" not in parts) or (repo == "kilakituadmin" and "admin" not in parts):
            continue
        procs.append(subprocess.Popen(["npm", "run", "dev:local"], cwd=os.path.join(ROOT, repo), env=frontend_env(),
                                      stdout=open(os.path.join(LOGS, f"{repo}.log"), "w"), stderr=subprocess.STDOUT,
                                      start_new_session=True))

    def stop(*_):
        print("\nStopping everything…")
        for p in procs:
            try:
                os.killpg(p.pid, signal.SIGTERM)
            except Exception:
                pass
        if server:
            server.shutdown()
        print("Stopped. Your demo shop is kept; run again to continue, or --reset to start clean.")
        sys.exit(0)
    signal.signal(signal.SIGINT, stop)
    signal.signal(signal.SIGTERM, stop)

    if not wait(healthy, 900, "the engine"):
        print(f"The engine did not start. Its log: {os.path.join(LOGS, 'engine.log')} - tell your developer.")
        stop()
    seed()
    # The unpaid-order hold is an admin setting (Settings > checkout.unpaid_hold_minutes,
    # 5-120 minutes, default 30). 5 keeps the demo moving; staff can change it in the admin.
    psql("update tbl_setting set svalue='5', updatedby='demo' where skey='checkout.unpaid_hold_minutes'")
    if "--no-story" not in sys.argv:
        try:
            seed_story()
        except Exception as e:  # the demo still runs without its story
            print(f"  (demo story not fully set up: {e})")
    if "shop" in parts:
        wait(lambda: port_open(4201) and port_open(4300), 600, "the shop and admin")

    print(f"""
\033[1mKilaKitu demo is running.\033[0m

  Shop        http://localhost:4201
  Admin       http://localhost:4300     sign in: {ADMIN_EMAIL}  /  {ADMIN_PASSWORD}
  Fake phone  http://localhost:{PHONE_PORT}    M-Pesa prompts and text messages appear here

Demo accounts (password for all three: {DEMO_PASSWORD})
  njeri@demo.kilakitu    Njeri Phone Hub - retailer application waiting for approval
  otieno@demo.kilakitu   Otieno Electronics - approved retailer, credit order waiting
  achieng@demo.kilakitu  shopper watching the sold-out USB-HDMI adapter
Promo codes: KARIBU10 (10% off, min KES 2,000) and DEMO500 (KES 500 off over KES 3,000)
Live deal: Dell Latitude at KES 34,999 (3 units). Headset deal starts in 15 minutes.

Try: buy something in the shop -> approve (or cancel) the prompt on the fake phone ->
watch the shop confirm it and the order + payment appear in the admin.
Unpaid orders give their stock back after 5 minutes in the demo (30 live).

Press Ctrl+C here to stop everything.
""")
    if "shop" in parts:
        try:
            subprocess.run(["open", "http://localhost:4201"], check=False)
            subprocess.run(["open", f"http://localhost:{PHONE_PORT}"], check=False)
        except Exception:
            pass
    while True:
        time.sleep(5)
        if procs[0].poll() is not None:
            print(f"The engine stopped unexpectedly. Log: {os.path.join(LOGS, 'engine.log')}")
            stop()


def frontend_env():
    """Angular 14 does not run on the newest Node; use an nvm Node 18 when there is one."""
    env = dict(os.environ)
    base = os.path.expanduser("~/.nvm/versions/node")
    versions = sorted(v for v in (os.listdir(base) if os.path.isdir(base) else []) if v.startswith("v18."))
    if versions:
        env["PATH"] = os.path.join(base, versions[-1], "bin") + os.pathsep + env.get("PATH", "")
    return env


def java17_home():
    try:
        out = subprocess.run(["/usr/libexec/java_home", "-v", "17"], capture_output=True, text=True)
        return out.stdout.strip() if out.returncode == 0 else None
    except Exception:
        return None


def run_phone_only():
    if port_open(PHONE_PORT):
        sys.exit(f"The fake phone is already running on port {PHONE_PORT}.")
    server = ThreadingHTTPServer(("127.0.0.1", PHONE_PORT), PhoneHandler)
    print(f"Fake phone running: http://localhost:{PHONE_PORT}   (Ctrl+C to stop)")
    try:
        subprocess.run(["open", f"http://localhost:{PHONE_PORT}"], check=False)
    except Exception:
        pass
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nFake phone stopped. (Prompts and texts shown so far are forgotten.)")


def run_frontend(repo, port):
    if port_open(port):
        sys.exit(f"Port {port} is already in use.")
    if not port_open(ENGINE_PORT):
        print("Note: the engine is not running yet - start it with:  python3 scripts/demo.py --only engine")
    print(f"Starting {repo} on http://localhost:{port} (compiles first: 1-3 minutes). Ctrl+C to stop.")
    try:
        subprocess.run(["npm", "run", "dev:local"], cwd=os.path.join(ROOT, repo), env=frontend_env())
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
