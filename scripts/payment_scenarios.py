#!/usr/bin/env python3
"""
KilaKitu payment & stock acceptance tests (release gates 2-3).

Runs the NEW engine on this Mac against a throwaway database and a fake
Safaricom, then plays out the scenarios from the release review and checks
the money and stock after each one. Nothing real is charged, texted or
touched: M-Pesa, SMS and email all point at a local stand-in.

    python3 scripts/payment_scenarios.py

Takes about 8 minutes (one scenario waits for the 5-minute expiry). Prints
PASS/FAIL per check and exits non-zero if anything failed. Full engine log:
payment-scenarios.log next to this project.
"""
import json
import os
import signal
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ENGINE_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DB = "kilakitu_paytest"
ENGINE_PORT = 8097
MOCK_PORT = 18099
API = f"http://localhost:{ENGINE_PORT}/api/kilakitu/v1"
LOG = os.path.join(ENGINE_DIR, "payment-scenarios.log")
ADMIN_EMAIL, ADMIN_PHONE, ADMIN_PASSWORD = "paytest-admin@example.com", "0700000999", "PayTest-Only-2026!"

results = []


def check(name, ok, detail=""):
    results.append((name, bool(ok)))
    mark = "\033[32mPASS\033[0m" if ok else "\033[31mFAIL\033[0m"
    print(f"  {mark}  {name}" + (f"   ({detail})" if detail and not ok else ""))


# --------------------------------------------------------------- fake Safaricom
class Safaricom:
    """What the next STK push / STK query will answer. Tests set these."""
    push_ok = True
    query = {}            # checkout id -> "success" | "fail" | "outage"
    default_query = "outage"   # unless a test says otherwise, Safaricom "can't answer yet"
    counter = 0
    pushes = []
    sms = []              # phone numbers texts were sent to
    lock = threading.Lock()


class MockHandler(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def _send(self, obj, status=200):
        body = json.dumps(obj).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):  # OAuth token
        self._send({"access_token": "mock-token", "expires_in": "3599"})

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        req = json.loads(self.rfile.read(length) or b"{}")
        if self.path.startswith("/stk"):
            with Safaricom.lock:
                Safaricom.counter += 1
                cid = f"ws_CO_TEST_{Safaricom.counter}"
                Safaricom.pushes.append({"checkout": cid, "amount": int(float(req.get("Amount", 0))),
                                         "account": req.get("AccountReference")})
            if not Safaricom.push_ok:
                return self._send({"ResponseCode": "1", "ResponseDescription": "Invalid PhoneNumber",
                                   "MerchantRequestID": "m", "CheckoutRequestID": cid})
            return self._send({"ResponseCode": "0", "ResponseDescription": "Success. Request accepted",
                               "MerchantRequestID": "m" + cid, "CheckoutRequestID": cid,
                               "CustomerMessage": "ok"})
        if self.path.startswith("/query"):
            cid = req.get("CheckoutRequestID")
            mode = Safaricom.query.get(cid, Safaricom.default_query)
            if mode == "outage":
                return self._send({"errorCode": "500.001.1001", "errorMessage": "The transaction is being processed"}, 500)
            if mode == "success":
                return self._send({"ResultCode": "0", "ResultDesc": "The service request is processed successfully."})
            return self._send({"ResultCode": "1032", "ResultDesc": "Request cancelled by user"})
        if self.path.startswith("/sms"):
            with Safaricom.lock:
                Safaricom.sms.append(str(req.get("phone", "")))
            return self._send({"status": True})
        self._send({"ResultCode": 0, "ResultDesc": "Accepted"})


# ------------------------------------------------------------------ helpers
def http(method, path, params=None, body=None, token=None, ok_codes=(200,)):
    url = (path if path.startswith("http") else API + path)
    if params:
        url += "?" + urllib.parse.urlencode(params, doseq=True)
    data = json.dumps(body).encode() if body is not None else (b"" if method == "POST" else None)
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Accept", "application/json")
    if body is not None:
        req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            raw = r.read().decode()
            return r.status, (json.loads(raw) if raw.strip() else None)
    except urllib.error.HTTPError as e:
        raw = e.read().decode()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, raw
    except (urllib.error.URLError, ConnectionError, TimeoutError):
        return 0, None


def psql(sql):
    out = subprocess.run(["psql", "-d", DB, "-Atc", sql], capture_output=True, text=True)
    if out.returncode != 0:
        raise RuntimeError(out.stderr)
    return out.stdout.strip()


def order_row(order_id):
    r = psql(f"select status, coalesce(amountreceived,-1), balance, totalcost, coalesce(stockreleased,false) "
             f"from tbl_order where id={order_id}").split("|")
    return {"status": int(r[0]), "received": int(r[1]), "balance": int(r[2]), "total": int(r[3]),
            "released": r[4] == "t"}


def stock(pid):
    return int(psql(f"select quantity from tbl_product where id={pid}"))


def set_stock(pid, qty):
    psql(f"update tbl_product set quantity={qty} where id={pid}")


_phone_counter = [0]


def fresh_phone():
    """A different customer per order, so the per-customer limits only bite where tested."""
    _phone_counter[0] += 1
    return "0713" + str(100000 + _phone_counter[0])


def checkout(pid, qty=1, tag="Mpesa", amountpaid=None, status=1, phone=None, token=None):
    phone = phone or fresh_phone()
    params = {"phone": phone, "productid": [f"{pid}:{qty}"], "totalcost": 1, "amountpaid": amountpaid or 0,
              "balance": 0, "tag": tag, "status": status, "saleagent": "0", "offer": 0,
              "deliveryaddress": "Test street", "deliveryzone": "", "platform": "test"}
    path = "/order/saveIncognitoCash" if tag == "Pay on delivery" else "/order/saveIncognito"
    return http("POST", path, params, token=token)


def wait_for_push(order_account, timeout=15):
    end = time.time() + timeout
    while time.time() < end:
        for p in Safaricom.pushes:
            if p["account"] == order_account:
                return p
        time.sleep(0.3)
    return None


def callback(checkout_id, claimed_code="0", amount=None):
    item = [{"Name": "Amount", "Value": amount or 1}, {"Name": "MpesaReceiptNumber", "Value": "TEST" + checkout_id[-4:]},
            {"Name": "TransactionDate", "Value": 20260919120000}]
    body = {"Body": {"stkCallback": {"MerchantRequestID": "m", "CheckoutRequestID": checkout_id,
                                     "ResultCode": claimed_code, "ResultDesc": "claimed",
                                     "CallbackMetadata": {"Item": item}}}}
    return http("POST", "/mps/expresscallback", body=body)


def payment_status(order):
    return http("GET", "/order/paymentstatus", {"orderid": order["id"], "paybillref": order["paybillref"]})[1]


def wait_until(fn, timeout, step=1.0):
    end = time.time() + timeout
    while time.time() < end:
        if fn():
            return True
        time.sleep(step)
    return False


# --------------------------------------------------------------------- setup
def setup():
    print("\nSetting up: throwaway database, fake Safaricom, engine…")
    subprocess.run(["psql", "-d", "postgres", "-qc", f"DROP DATABASE IF EXISTS {DB}"], check=True)
    subprocess.run(["psql", "-d", "postgres", "-qc", f"CREATE DATABASE {DB}"], check=True)

    server = ThreadingHTTPServer(("127.0.0.1", MOCK_PORT), MockHandler)
    threading.Thread(target=server.serve_forever, daemon=True).start()

    mock = f"http://127.0.0.1:{MOCK_PORT}"
    env = dict(os.environ,
               DB_URL=f"jdbc:postgresql://localhost:5432/{DB}",
               DB_USERNAME=os.environ.get("PGUSER", "postgres"), DB_PASSWORD=os.environ.get("PGPASSWORD", ""),
               SERVER_PORT=str(ENGINE_PORT),
               JWT_SECRET="dGVzdC1vbmx5LXNlY3JldC1mb3ItcGF5bWVudC1zY2VuYXJpb3MtMDEyMzQ1Njc4OWFiY2RlZg==",
               MPESA_SHORTCODE="174379", MPESA_PASSKEY="test", MPESA_CONSUMER_KEY="k", MPESA_CONSUMER_SECRET="s",
               MPESA_TOKEN_URL=mock + "/oauth", MPESA_STK_PUSH_URL=mock + "/stk", MPESA_STK_QUERY_URL=mock + "/query",
               MPESA_STK_CALLBACK_URL=f"http://localhost:{ENGINE_PORT}/api/kilakitu/v1/mps/expresscallback",
               SMS_TOKEN="test", SMS_ENDPOINT=mock + "/sms",
               SMS_MAXPERPHONEPERHOUR="2", LOW_STOCK_ALERT_PHONE="",
               BOOTSTRAP_ADMIN_EMAIL=ADMIN_EMAIL, BOOTSTRAP_ADMIN_PHONE=ADMIN_PHONE,
               BOOTSTRAP_ADMIN_PASSWORD=ADMIN_PASSWORD,
               UPLOAD_PATH="/tmp/kk-paytest-up", PRIVATE_UPLOAD_PATH="/tmp/kk-paytest-priv",
               # Speed the reconciler up so the test takes minutes, not hours.
               APP_PAYMENTS_RECONCILEINTERVALMS="3000", APP_PAYMENTS_RECONCILEINITIALDELAYMS="3000",
               APP_PAYMENTS_RECONCILEMINAGEMS="2000", APP_PAYMENTS_RECONCILEBACKOFFMS="2000",
               APP_PAYMENTS_UNPAIDEXPIRYMINUTES="1",
               C2B_CONFIRMATIONS_ENABLED="true",
               APP_CHECKOUT_MAXOPENUNPAID="3", APP_CHECKOUT_MAXOPENCASH="2")
    args = ["sh", "./mvnw", "-q", "clean", "spring-boot:run"]  # clean: drop stale migrations from earlier builds
    log = open(LOG, "w")
    engine = subprocess.Popen(args, cwd=ENGINE_DIR, env=env, stdout=log, stderr=subprocess.STDOUT,
                              start_new_session=True)
    ok = wait_until(lambda: http("GET", f"http://localhost:{ENGINE_PORT}/actuator/health")[0] == 200, 600, 3)
    if not ok:
        stop(engine)
        sys.exit(f"Engine did not start - see {LOG}")

    # How long an unpaid order holds stock is a shop setting staff change in the
    # admin (Settings > checkout.unpaid_hold_minutes, 5-120, default 30); the
    # app.payments.unpaid-expiry-minutes property above is only its fallback.
    # 5 is the shortest the setting allows.
    psql("update tbl_setting set svalue='5', updatedby='payment-scenarios' where skey='checkout.unpaid_hold_minutes'")

    # Test catalogue: one product per scenario so they cannot interfere.
    for pid, price, qty in [(9012, 5000, 50), (9001, 5000, 5), (9002, 5000, 5), (9003, 10000, 5), (9004, 5000, 5), (9005, 5000, 5),
                            (9006, 5000, 5), (9007, 5000, 1), (9008, 5000, 5), (9009, 5000, 5), (9010, 5000, 5),
                            (9011, 5000, 5)]:
        psql("insert into tbl_product (id,name,category,subcategory,cost,discount,quantity,rating,status,weight,"
             f"latitude,longitude,classificationfk) values ({pid},'Test item {pid}','Tech Gadgets','Laptops',"
             f"{price},0,{qty},5,1,1,0,0,2)")
    return engine


def stop(engine):
    try:
        os.killpg(engine.pid, signal.SIGTERM)
        engine.wait(30)
    except Exception:
        try:
            os.killpg(engine.pid, signal.SIGKILL)
        except Exception:
            pass


# ----------------------------------------------------------------- scenarios
def run(engine):
    code, auth = http("POST", "/auth/authenticate", body={"email": ADMIN_EMAIL, "password": ADMIN_PASSWORD})
    admin = auth.get("access_token") if isinstance(auth, dict) else None
    check("first admin created and can sign in (A11)", code == 200 and admin, f"{code} {auth}")

    print("\n1. Forged 'status=4' on checkout (review issue 1)")
    code, o = checkout(9001, status=4)
    check("checkout accepted", code == 200, str(o))
    check("server ignored the client's status 4", o.get("status") == 1, f"status={o.get('status')}")
    ps = payment_status(o)
    check("payment-status does NOT report it paid", ps and not ps.get("confirmed"), str(ps))

    print("\n2. Full M-Pesa payment, then a duplicate callback")
    push = wait_for_push(o["paybillref"])
    check("STK prompt sent for the full amount", push and push["amount"] == 5000, str(push))
    check("stock reserved at checkout (5 -> 4)", stock(9001) == 4, f"stock={stock(9001)}")
    Safaricom.query[push["checkout"]] = "success"
    callback(push["checkout"], amount=999999)  # claimed amount must be ignored
    r = order_row(o["id"])
    check("order paid: status 4, received 5000, balance 0", (r["status"], r["received"], r["balance"]) == (4, 5000, 0), str(r))
    check("callback's claimed amount ignored (used what we asked for)", r["received"] == 5000, str(r))
    check("stock not taken a second time on payment", stock(9001) == 4, f"stock={stock(9001)}")
    callback(push["checkout"])
    r = order_row(o["id"])
    check("duplicate callback changes nothing", r["received"] == 5000 and stock(9001) == 4, str(r))
    check("payment-status reports confirmed", payment_status(o).get("confirmed") is True)

    print("\n3. Deposit: KES 2,000 on a KES 10,000 order (review issue 3)")
    code, o = checkout(9003, tag="Deposit", amountpaid=2000)
    r = order_row(o["id"])
    check("before payment: received 0, balance 10,000", (r["received"], r["balance"]) == (0, 10000), str(r))
    push = wait_for_push(o["paybillref"])
    check("STK prompt for the deposit only", push and push["amount"] == 2000, str(push))
    Safaricom.query[push["checkout"]] = "success"
    callback(push["checkout"])
    r = order_row(o["id"])
    check("after payment: received 2,000, balance 8,000", (r["received"], r["balance"]) == (2000, 8000), str(r))

    print("\n4. Failed / cancelled prompt")
    code, o = checkout(9004)
    push = wait_for_push(o["paybillref"])
    check("stock reserved (5 -> 4)", stock(9004) == 4)
    Safaricom.query[push["checkout"]] = "fail"
    callback(push["checkout"], claimed_code="1032")
    r = order_row(o["id"])
    check("order marked failed, nothing received", r["status"] == -1 and r["received"] == 0, str(r))
    check("reserved stock put back (4 -> 5)", stock(9004) == 5, f"stock={stock(9004)}")

    print("\n5. Forged callback claiming success that Safaricom denies")
    code, o = checkout(9005)
    push = wait_for_push(o["paybillref"])
    Safaricom.query[push["checkout"]] = "fail"
    callback(push["checkout"], claimed_code="0")
    r = order_row(o["id"])
    check("not paid - the claim was checked with Safaricom", r["status"] != 4 and r["received"] == 0, str(r))

    print("\n6. Safaricom query down during a real payment, then back (review issue 4)")
    code, o = checkout(9006)
    push = wait_for_push(o["paybillref"])
    Safaricom.query[push["checkout"]] = "outage"
    callback(push["checkout"])
    r = order_row(o["id"])
    check("left pending while unverifiable", r["status"] == 1 and r["received"] == 0, str(r))
    Safaricom.query[push["checkout"]] = "success"
    ok = wait_until(lambda: order_row(o["id"])["status"] == 4, 40)
    r = order_row(o["id"])
    check("reconciler confirmed it with no new callback and no second prompt",
          ok and r["received"] == 5000 and sum(1 for p in Safaricom.pushes if p["account"] == o["paybillref"]) == 1, str(r))

    print("\n7. Two buyers, one last unit (review issue 5)")
    answers = []
    t = [threading.Thread(target=lambda ph=ph: answers.append(checkout(9007, phone=ph))) for ph in ("0711111111", "0722222222")]
    [x.start() for x in t]
    [x.join() for x in t]
    oks = [a for a in answers if a[0] == 200]
    check("exactly one checkout succeeds", len(oks) == 1, str([a[0] for a in answers]))
    check("the other is refused with a clear message", any(a[0] == 400 for a in answers), str(answers))
    check("stock is 0, never negative", stock(9007) == 0, f"stock={stock(9007)}")

    print("\n8. Cancelling orders (review issue 2)")
    code, o = checkout(9008)
    check("stock reserved (5 -> 4)", stock(9008) == 4)
    code, _ = http("POST", "/order/fulfilment", {"orderid": o["id"], "status": "CANCELLED", "note": "test"}, token=admin)
    check("admin can cancel", code == 200, str(code))
    check("unpaid cancel returns the reserved unit once (4 -> 5)", stock(9008) == 5, f"stock={stock(9008)}")
    code, _ = http("POST", "/order/fulfilment", {"orderid": o["id"], "status": "RETURNED", "note": "again"}, token=admin)
    check("a second release never adds stock again", stock(9008) == 5, f"stock={stock(9008)}")
    set_stock(9009, 5)
    code, o = checkout(9009, tag="Pay on delivery")
    check("pay-on-delivery reserves (5 -> 4)", stock(9009) == 4)
    http("POST", "/order/fulfilment", {"orderid": o["id"], "status": "CANCELLED", "note": "test"}, token=admin)
    check("pay-on-delivery cancel restores exactly once (4 -> 5)", stock(9009) == 5, f"stock={stock(9009)}")

    print("\n9. Paybill payment, delivered twice by Safaricom")
    code, o = checkout(9010, tag="Deposit", amountpaid=1000)
    c2b = {"TransactionType": "Pay Bill", "TransID": "TESTC2B001", "TransTime": "20260919120000",
           "TransAmount": "1500", "BusinessShortCode": "174379", "BillRefNumber": o["paybillref"],
           "OrgAccountBalance": "0", "MSISDN": "254712345678", "FirstName": "Test"}
    http("POST", "/mps/c2b/confirmation", body=c2b)
    http("POST", "/mps/c2b/confirmation", body=c2b)
    r = order_row(o["id"])
    check("counted once: received 1,500, balance 3,500", (r["received"], r["balance"]) == (1500, 3500), str(r))

    print("\n10. Nobody pays: reservation expires after 5 minutes (shortest the admin setting allows; 30 by default)")
    Safaricom.push_ok = False
    code, o = checkout(9011)
    check("stock reserved (5 -> 4)", stock(9011) == 4)
    ok = wait_until(lambda: stock(9011) == 5, 420, 5)
    r = order_row(o["id"])
    check("expired: marked failed, stock back (4 -> 5)", ok and r["status"] == -1, str(r))
    Safaricom.push_ok = True

    print("\n12. Cheating attempts at checkout")
    code, r = checkout(9012, tag="Deposit", amountpaid=1)
    check("KES 1 'deposit' on a KES 5,000 order refused (min 20%)", code == 400, str((code, r)))
    code, r = checkout(9012, tag="Lipa Mdogo Mdogo", amountpaid=2000)
    check("Lipa Mdogo refused for a guest who was never approved", code == 400, str((code, r)))
    code, r = checkout(9012, qty=11)
    check("11 of one item refused (max 10 online)", code == 400, str((code, r)))
    hoarder = "0799000111"
    codes = [checkout(9012, phone=hoarder)[0] for _ in range(4)]
    check("one phone can hold 3 unpaid orders, the 4th is refused", codes == [200, 200, 200, 400], str(codes))
    faker = "0799000222"
    codes = [checkout(9012, tag="Pay on delivery", phone=faker)[0] for _ in range(3)]
    check("one phone can hold 2 open pay-on-delivery orders, the 3rd is refused", codes == [200, 200, 400], str(codes))

    print("\n13. SMS bombing: one phone cannot be flooded with texts")
    victim = "0799000333"
    for _ in range(3):
        checkout(9012, phone=victim)      # each order texts the customer
    time.sleep(3)
    sent = Safaricom.sms.count("254799000333")
    check("3 texts requested, only 2 sent (test limit 2/hour; live 6/hour, 15/day)", sent == 2, f"sent={sent}")

    print("\n11. Payment arrives AFTER the order expired")
    cid = psql(f"select mpesaexpresscheckoutrequestid from tbl_payment where orderfk={o['id']} order by id desc limit 1")
    psql(f"update tbl_payment set paymentstatus='pending', mpesaexpresscheckoutrequestid='LATE{o['id']}' where orderfk={o['id']}")
    Safaricom.query[f"LATE{o['id']}"] = "success"
    callback(f"LATE{o['id']}")
    r = order_row(o["id"])
    note = psql(f"select count(*) from tbl_order_status_history where orderfk={o['id']} and note like '%after this order was cancelled%'")
    check("money recorded, staff told to reinstate or refund", r["received"] == 5000 and note == "1", f"{r} notes={note}")


def main():
    import getpass
    if "PGUSER" not in os.environ:
        os.environ["PGUSER"] = input("Local Postgres user [postgres]: ").strip() or "postgres"
    if "PGPASSWORD" not in os.environ:
        os.environ["PGPASSWORD"] = getpass.getpass(f"Password for {os.environ['PGUSER']} (Enter if none): ")
    os.environ.setdefault("PGHOST", "localhost")
    engine = setup()
    try:
        run(engine)
    finally:
        stop(engine)
        subprocess.run(["psql", "-d", "postgres", "-qc", f"DROP DATABASE IF EXISTS {DB}"])
    failed = [n for n, ok in results if not ok]
    print(f"\n{len(results) - len(failed)} passed, {len(failed)} failed. Engine log: {LOG}")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
