#!/usr/bin/env python3
"""
Kiểm tra UAT tự động theo SRS mục 8 (T51) – chạy với hệ thống đã deploy (sau seed_demo.py), gọi API thật qua
api-gateway (hoặc qua Caddy https://DOMAIN). Chỉ dùng thư viện chuẩn Python 3.9+.

    # Bảo mật (xác thực, phân quyền vai trò / kho, header nội bộ, CORS, rate limit, khóa tài khoản...)
    GATEWAY_URL=http://localhost:8080 ADMIN_PASSWORD=... python3 deploy/uat/uat_check.py security
    # Hiệu năng: đo p95 các API đọc chính, đạt khi p95 <= 500 ms (SRS 8 – hiệu năng)
    GATEWAY_URL=http://localhost:8080 ADMIN_PASSWORD=... python3 deploy/uat/uat_check.py perf
    # Cả hai, ghi kết quả ra file Markdown để dán vào biên bản UAT
    python3 deploy/uat/uat_check.py all --report Docs/uat/ket-qua-uat.md

Trên Windows cmd: set GATEWAY_URL=... rồi gọi python deploy\\uat\\uat_check.py security

Biến môi trường:
    GATEWAY_URL      mặc định http://localhost:8080
    TENANT           mặc định tigernet
    ADMIN_USERNAME   mặc định admin
    ADMIN_PASSWORD   bắt buộc
    DEMO_PASSWORD    bắt buộc, mật khẩu tài khoản demo đã dùng khi chạy seed_demo.py
    PERF_REQUESTS    số request mỗi API (mặc định 200), PERF_CONCURRENCY số luồng song song (mặc định 10)
    P95_LIMIT_MS     ngưỡng p95 (mặc định 500)

Lưu ý: rate limit gateway mặc định 20 request/giây/user (burst 40). Khi đo hiệu năng script chia tải cho nhiều
tài khoản demo; nếu vẫn gặp 429 thì tăng RATE_LIMIT_PER_SECOND / RATE_LIMIT_BURST lúc đo hoặc giảm PERF_CONCURRENCY.
Kiểm tra khóa tài khoản tạo một tài khoản tạm "uat.lock.<giờ>" rồi vô hiệu hóa nó sau khi xong.

Mã thoát: 0 = mọi mục đạt, 1 = có mục không đạt.
"""
import argparse
import base64
import concurrent.futures
import hashlib
import hmac
import json
import os
import statistics
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, datetime, timedelta

GATEWAY = os.environ.get("GATEWAY_URL", "http://localhost:8080").rstrip("/")
TENANT = os.environ.get("TENANT", "tigernet")
ADMIN_USERNAME = os.environ.get("ADMIN_USERNAME", "admin")
ADMIN_PASSWORD = os.environ.get("ADMIN_PASSWORD", "")
DEMO_PASSWORD = os.environ.get("DEMO_PASSWORD", "")
PERF_REQUESTS = int(os.environ.get("PERF_REQUESTS", "200"))
PERF_CONCURRENCY = int(os.environ.get("PERF_CONCURRENCY", "10"))
P95_LIMIT_MS = float(os.environ.get("P95_LIMIT_MS", "500"))


# --------------------------------------------------------------------------- HTTP


class Resp:
    def __init__(self, status, body, headers, ms):
        self.status = status
        self.body = body
        self.headers = headers
        self.ms = ms

    def json(self):
        try:
            return json.loads(self.body or b"null")
        except ValueError:
            return None

    def code(self):
        j = self.json()
        if isinstance(j, dict) and isinstance(j.get("error"), dict):
            return j["error"].get("code")
        return None

    def data(self):
        j = self.json()
        return j.get("data") if isinstance(j, dict) else None


def http(method, path, token=None, body=None, headers=None, timeout=30):
    url = path if path.startswith("http") else GATEWAY + path
    h = {"Accept": "application/json", "X-Tenant-Id": TENANT}
    if token:
        h["Authorization"] = "Bearer " + token
    data = None
    if body is not None:
        data = json.dumps(body).encode()
        h["Content-Type"] = "application/json"
    h.update(headers or {})
    req = urllib.request.Request(url, data=data, method=method, headers=h)
    start = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            payload = r.read()
            return Resp(r.status, payload, dict(r.headers), (time.perf_counter() - start) * 1000)
    except urllib.error.HTTPError as e:
        payload = e.read()
        return Resp(e.code, payload, dict(e.headers), (time.perf_counter() - start) * 1000)


def login(username, password):
    r = http("POST", "/api/v1/auth/login", body={"username": username, "password": password})
    if r.status != 200:
        raise SystemExit(f"Không đăng nhập được {username}: HTTP {r.status} {r.code()} – kiểm tra mật khẩu / seed")
    return r.data()["accessToken"]


def rows(data):
    if isinstance(data, dict):
        return data.get("content") or []
    return data or []


def b64url(raw):
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode()


def forged_token(alg="HS256", secret=b"khoa-gia-mao-khong-phai-cua-he-thong-0123456789", role="ADMIN"):
    """JWT tự ký bằng khóa sai (hoặc alg=none) với quyền ADMIN – gateway phải từ chối."""
    now = int(time.time())
    header = b64url(json.dumps({"alg": alg, "typ": "JWT"}).encode())
    claims = b64url(json.dumps({"sub": "1", "username": "admin", "tenant": TENANT, "roles": [role],
                                "allWarehouses": True, "iat": now, "exp": now + 600}).encode())
    signing_input = f"{header}.{claims}".encode()
    if alg == "none":
        return f"{header}.{claims}."
    sig = hmac.new(secret, signing_input, hashlib.sha256).digest()
    return f"{header}.{claims}.{b64url(sig)}"


# --------------------------------------------------------------------------- kết quả


class Report:
    def __init__(self):
        self.items = []  # (nhóm, mục, đạt?, chi tiết)
        self.perf = []  # (api, n, lỗi, p50, p95, p99, max, đạt?)
        self.rate_limited = 0

    def check(self, group, name, ok, detail=""):
        self.items.append((group, name, bool(ok), detail))
        mark = "ĐẠT " if ok else "LỖI "
        print(f"  [{mark}] {name}" + (f" – {detail}" if detail else ""))
        return ok

    def failed(self):
        return [i for i in self.items if not i[2]] + [p for p in self.perf if not p[7]]

    def markdown(self):
        out = [f"# Kết quả kiểm tra UAT tự động", "",
               f"- Thời điểm: {datetime.now().strftime('%d/%m/%Y %H:%M')}",
               f"- Hệ thống: `{GATEWAY}` (tenant `{TENANT}`)",
               f"- Tổng: {len(self.items) + len(self.perf)} mục, không đạt: {len(self.failed())}", ""]
        if self.items:
            out += ["## Bảo mật", "", "| Nhóm | Mục kiểm tra | Kết quả | Chi tiết |", "|---|---|---|---|"]
            for g, n, ok, d in self.items:
                out.append(f"| {g} | {n} | {'Đạt' if ok else '**Không đạt**'} | {d.replace('|', '/')} |")
            out.append("")
        if self.perf:
            out += [f"## Hiệu năng (ngưỡng p95 ≤ {P95_LIMIT_MS:.0f} ms, {PERF_CONCURRENCY} luồng song song)", "",
                    "| API | Số request | Lỗi | p50 (ms) | p95 (ms) | p99 (ms) | max (ms) | Kết quả |",
                    "|---|---|---|---|---|---|---|---|"]
            for api, n, err, p50, p95, p99, mx, ok in self.perf:
                out.append(f"| `{api}` | {n} | {err} | {p50:.0f} | {p95:.0f} | {p99:.0f} | {mx:.0f} | "
                           f"{'Đạt' if ok else '**Không đạt**'} |")
            if self.rate_limited:
                out.append("")
                out.append(f"Bị rate limit 429 {self.rate_limited} lần (đã gửi lại, không tính thời gian) – số luồng "
                           "song song thực tế thấp hơn cấu hình.")
            out.append("")
        return "\n".join(out)


# --------------------------------------------------------------------------- bảo mật


def warehouses_by_code(admin):
    r = http("GET", "/api/v1/warehouses?size=100", admin)
    return {w.get("code"): w.get("id") for w in rows(r.data())}


def security(rep):
    print("\n== Bảo mật ==")
    admin = login(ADMIN_USERNAME, ADMIN_PASSWORD)
    wh = warehouses_by_code(admin)
    try:
        thukho_hn = login("thukho.hn", DEMO_PASSWORD)
        banhang_hn = login("banhang.hn", DEMO_PASSWORD)
    except SystemExit as e:
        print(f"  (bỏ qua kiểm tra theo vai trò / kho: {e})")
        thukho_hn = banhang_hn = None

    g = "Xác thực"
    protected = ["/api/v1/users", "/api/v1/products", "/api/v1/stocks", "/api/v1/exports", "/api/v1/debts/customers",
                 "/api/v1/reports/inventory", "/api/v1/dashboard", "/api/v1/audit-logs", "/api/v1/admin/backups"]
    bad = [p for p in protected if http("GET", p).status != 401]
    rep.check(g, "Gọi API không có token → 401", not bad, ", ".join(bad) or f"{len(protected)} API")
    r = http("GET", "/api/v1/users", forged_token())
    rep.check(g, "JWT ký bằng khóa giả (role ADMIN) → 401", r.status == 401, f"HTTP {r.status} {r.code() or ''}")
    r = http("GET", "/api/v1/users", forged_token(alg="none"))
    rep.check(g, "JWT alg=none → 401", r.status == 401, f"HTTP {r.status} {r.code() or ''}")
    r = http("GET", "/api/v1/users", "abc.def.ghi")
    rep.check(g, "Token rác → 401", r.status == 401, f"HTTP {r.status}")
    r = http("POST", "/api/v1/auth/login", body={"username": ADMIN_USERNAME, "password": "sai-mat-khau-" + "x" * 5})
    leak = b"Exception" in r.body or b"at com." in r.body
    rep.check(g, "Sai mật khẩu → 401, thông báo chung, không lộ stack trace", r.status == 401 and not leak,
              f"HTTP {r.status} {r.code() or ''}")
    r1 = http("POST", "/api/v1/auth/login", body={"username": "khong-ton-tai-uat", "password": "Abcd1234"})
    rep.check(g, "Tài khoản không tồn tại trả cùng mã lỗi với sai mật khẩu (không dò được username)",
              r1.code() == "INVALID_CREDENTIALS", f"{r1.code()}")

    g = "Bề mặt API"
    internal = ["/internal/users/1", "/internal/warehouses/exists?ids=1", "/api/v1/internal/stocks/check"]
    exposed = [p for p in internal if http("GET", p, admin).status not in (401, 403, 404)]
    rep.check(g, "API nội bộ /internal/** không gọi được qua gateway", not exposed, ", ".join(exposed) or "404")
    r = http("GET", "/actuator/env", admin)
    rep.check(g, "/actuator/env không lộ ra ngoài", r.status in (401, 403, 404), f"HTTP {r.status}")
    r = http("GET", "/api/v1/khong-co-api-nay", admin)
    rep.check(g, "Đường dẫn lạ → 404, không lộ stack trace", r.status == 404 and b"at com." not in r.body,
              f"HTTP {r.status}")
    r = http("GET", "/api/v1/products?q=" + urllib.parse.quote("' OR 1=1 -- ;DROP TABLE products"), admin)
    rep.check(g, "Chuỗi SQL injection trong ô tìm kiếm không gây lỗi 500", r.status < 500, f"HTTP {r.status}")

    g = "CORS / header"
    r = http("OPTIONS", "/api/v1/products", headers={"Origin": "https://evil.example.com",
                                                      "Access-Control-Request-Method": "GET"})
    allow = {k.lower(): v for k, v in r.headers.items()}.get("access-control-allow-origin")
    rep.check(g, "Origin lạ không được CORS cho phép", allow not in ("*", "https://evil.example.com"),
              f"Access-Control-Allow-Origin={allow}")
    if GATEWAY.startswith("https://"):
        r = http("GET", "/")
        hdr = {k.lower(): v for k, v in r.headers.items()}
        rep.check(g, "HTTPS có HSTS + X-Content-Type-Options", "strict-transport-security" in hdr
                  and hdr.get("x-content-type-options") == "nosniff", "")
        try:
            plain = urllib.request.urlopen(GATEWAY.replace("https://", "http://", 1) + "/", timeout=10)
            rep.check(g, "HTTP tự chuyển sang HTTPS", plain.geturl().startswith("https://"), plain.geturl())
        except Exception as e:  # noqa: BLE001 – chỉ ghi nhận
            rep.check(g, "HTTP tự chuyển sang HTTPS", False, str(e))

    if thukho_hn and banhang_hn:
        g = "Phân quyền vai trò"
        cases = [(banhang_hn, "GET", "/api/v1/users", "Bán hàng xem danh sách người dùng"),
                 (thukho_hn, "GET", "/api/v1/audit-logs", "Thủ kho xem nhật ký thao tác"),
                 (thukho_hn, "GET", "/api/v1/admin/backups", "Thủ kho xem danh sách backup"),
                 (banhang_hn, "PUT", "/api/v1/settings", "Bán hàng sửa cấu hình hệ thống"),
                 (thukho_hn, "GET", "/api/v1/debts/customers", "Thủ kho xem công nợ"),
                 (thukho_hn, "GET", "/api/v1/reports/revenue", "Thủ kho xem báo cáo doanh thu")]
        for tok, method, path, name in cases:
            r = http(method, path, tok, body={} if method != "GET" else None)
            rep.check(g, name + " → 403", r.status == 403, f"HTTP {r.status} {r.code() or ''}")
        # Header giả mạo: gateway phải xóa X-User-* client gửi lên rồi gắn lại từ JWT
        r = http("GET", "/api/v1/users", banhang_hn, headers={"X-User-Id": "1", "X-User-Roles": "ADMIN",
                                                              "X-User-All-Warehouses": "true",
                                                              "X-Internal-Key": "dev-only-internal-key"})
        rep.check(g, "Gửi kèm header X-User-Roles: ADMIN giả → vẫn 403", r.status == 403, f"HTTP {r.status}")

        g = "Phân quyền theo kho"
        other = wh.get("DN01") or wh.get("HCM01")
        if other:
            r = http("GET", f"/api/v1/stocks?warehouseId={other}", thukho_hn)
            rep.check(g, "Thủ kho HN01 xem tồn kho DN01 → 403", r.status == 403, f"HTTP {r.status} {r.code() or ''}")
            r = http("GET", f"/api/v1/exports?warehouseId={other}", banhang_hn)
            rep.check(g, "Bán hàng HN01 xem phiếu xuất DN01 → 403", r.status == 403,
                      f"HTTP {r.status} {r.code() or ''}")
            r = http("GET", f"/api/v1/dashboard?warehouseIds={other}", thukho_hn)
            rep.check(g, "Thủ kho HN01 xem dashboard DN01 → 403", r.status == 403, f"HTTP {r.status} {r.code() or ''}")
            r = http("GET", f"/api/v1/stocks?warehouseId={wh.get('HN01')}", thukho_hn)
            rep.check(g, "Thủ kho HN01 xem tồn kho HN01 → 200", r.status == 200, f"HTTP {r.status}")
        else:
            print("  (không thấy kho DN01/HCM01 – chạy seed_demo.py trước)")

    g = "Mật khẩu / khóa tài khoản"
    stamp = datetime.now().strftime("%m%d%H%M%S")
    weak = http("POST", "/api/v1/users", admin, body={
        "username": f"uat.weak.{stamp}", "email": f"uat.weak.{stamp}@example.com", "fullName": "UAT yếu",
        "role": "MANAGER", "password": "123456"})
    rep.check(g, "Tạo người dùng mật khẩu yếu (123456) → 400", weak.status == 400, f"HTTP {weak.status} {weak.code()}")
    uname = f"uat.lock.{stamp}"
    created = http("POST", "/api/v1/users", admin, body={
        "username": uname, "email": f"{uname}@example.com", "fullName": "UAT khóa tài khoản", "role": "MANAGER",
        "password": "Uat@12345"})
    if created.status in (200, 201):
        uid = created.data()["id"]
        codes = [http("POST", "/api/v1/auth/login", body={"username": uname, "password": "Sai@12345"}).code()
                 for _ in range(5)]
        right = http("POST", "/api/v1/auth/login", body={"username": uname, "password": "Uat@12345"})
        rep.check(g, "Sai 5 lần liên tiếp → khóa tạm, đúng mật khẩu vẫn bị từ chối (423)",
                  codes[-1] == "ACCOUNT_LOCKED" and right.status == 423, f"{codes[-1]}, sau đó HTTP {right.status}")
        time.sleep(3)  # outbox → RabbitMQ → report-service
        logs = http("GET", "/api/v1/audit-logs?" + urllib.parse.urlencode(
            {"service": "identity-service", "entity": "USER", "entityId": uid, "size": 20}), admin)
        actions = {x.get("action") for x in rows(logs.data())}
        rep.check(g, "Nhật ký thao tác ghi CREATE + LOCK của tài khoản", {"CREATE", "LOCK"} <= actions,
                  ", ".join(sorted(a for a in actions if a)) or f"HTTP {logs.status}")
        http("PATCH", f"/api/v1/users/{uid}/status", admin, body={"active": False, "unlock": True})
    else:
        rep.check(g, "Tạo tài khoản tạm để thử khóa", False, f"HTTP {created.status} {created.code()}")

    g = "Chống dò OTP"
    statuses = [http("POST", "/api/v1/auth/forgot-password", body={"email": f"uat{i}@khong-co.example.com"}).status
                for i in range(12)]
    rep.check(g, "Gửi quên mật khẩu 12 lần liên tục → bị chặn 429", 429 in statuses,
              f"{statuses.count(429)} lần 429 (cần Redis cho rate limit)")


# --------------------------------------------------------------------------- hiệu năng


def perf_targets(wh):
    today = date.today()
    month_ago = (today - timedelta(days=30)).isoformat()
    hn = wh.get("HN01") or next(iter(wh.values()), 1)
    return [
        # (nhãn, đường dẫn, tài khoản)
        ("Đăng nhập", None, None),
        ("Danh sách sản phẩm", "/api/v1/products?page=0&size=20", "quanly"),
        ("Tìm sản phẩm", "/api/v1/products?q=camera&page=0&size=20", "banhang.hn"),
        ("Tồn kho theo kho", f"/api/v1/stocks?warehouseId={hn}&page=0&size=20", "thukho.hn"),
        ("Hàng dưới ngưỡng", f"/api/v1/stocks/low?warehouseId={hn}", "thukho.hn"),
        ("Danh sách phiếu xuất", f"/api/v1/exports?warehouseId={hn}&page=0&size=20", "banhang.hn"),
        ("Danh sách phiếu nhập", f"/api/v1/receipts?warehouseId={hn}&page=0&size=20", "thukho.hn"),
        ("Công nợ khách hàng", "/api/v1/debts/customers?page=0&size=20", "ketoan"),
        ("Dashboard", "/api/v1/dashboard?days=7", "quanly"),
        ("Báo cáo tồn kho", "/api/v1/reports/inventory", "quanly"),
        ("Báo cáo doanh thu tháng", f"/api/v1/reports/revenue?period=DAY&from={month_ago}&to={today}", "ketoan"),
        ("Thông báo chưa đọc", "/api/v1/notifications/unread-count", "thukho.hn"),
        ("Nhật ký thao tác", "/api/v1/audit-logs?page=0&size=20", "admin"),
        ("Danh sách người dùng", "/api/v1/users?page=0&size=20", "admin"),
    ]


def measure(label, fn, n, concurrency):
    for _ in range(min(5, n)):  # khởi động JIT / pool kết nối, không tính
        fn()
    times, errors, limited = [], 0, 0
    lock = threading.Lock()

    def one(_):
        nonlocal errors, limited
        r = fn()
        # 429 = rate limit của gateway (bảo vệ hệ thống, không phải chậm): chờ rồi gửi lại, không tính thời gian
        for attempt in range(20):
            if r.status != 429:
                break
            with lock:
                limited += 1
            time.sleep(0.25 * (attempt + 1))
            r = fn()
        with lock:
            if r.status >= 400:
                errors += 1
            times.append(r.ms)

    with concurrent.futures.ThreadPoolExecutor(max_workers=concurrency) as pool:
        list(pool.map(one, range(n)))
    times.sort()
    q = statistics.quantiles(times, n=100, method="inclusive")
    return label, n, errors, q[49], q[94], q[98], times[-1], limited


def perf(rep):
    print(f"\n== Hiệu năng: {PERF_REQUESTS} request/API, {PERF_CONCURRENCY} luồng, ngưỡng p95 {P95_LIMIT_MS:.0f} ms ==")
    tokens = {"admin": login(ADMIN_USERNAME, ADMIN_PASSWORD)}
    for u in ("quanly", "ketoan", "thukho.hn", "banhang.hn"):
        try:
            tokens[u] = login(u, DEMO_PASSWORD)
        except SystemExit:
            tokens[u] = tokens["admin"]
            print(f"  (không đăng nhập được {u}, dùng admin)")
    wh = warehouses_by_code(tokens["admin"])
    for label, path, user in perf_targets(wh):
        if path is None:
            # Đăng nhập: bcrypt cố ý chậm; đo ít hơn để không chạm rate limit theo IP
            n = max(20, PERF_REQUESTS // 5)
            fn = lambda: http("POST", "/api/v1/auth/login", body={"username": "quanly", "password": DEMO_PASSWORD})
            label_api = "POST /api/v1/auth/login"
        else:
            n = PERF_REQUESTS
            tok = tokens.get(user, tokens["admin"])
            fn = lambda p=path, t=tok: http("GET", p, t)
            label_api = "GET " + path.split("?")[0]
        res = measure(label, fn, n, PERF_CONCURRENCY)
        _, cnt, err, p50, p95, p99, mx, limited = res
        ok = p95 <= P95_LIMIT_MS and err == 0
        rep.perf.append((label_api, cnt, err, p50, p95, p99, mx, ok))
        rep.rate_limited += limited
        print(f"  [{'ĐẠT ' if ok else 'LỖI '}] {label:<26} p50 {p50:6.0f}  p95 {p95:6.0f}  p99 {p99:6.0f}  "
              f"max {mx:6.0f} ms  lỗi {err}/{cnt}" + (f"  (429 gửi lại {limited})" if limited else ""))
    if rep.rate_limited:
        print(f"  Lưu ý: {rep.rate_limited} lần bị rate limit 429 (đã gửi lại). Muốn đo đúng {PERF_CONCURRENCY} luồng "
              "song song thì tạm đặt RATE_LIMIT_PER_SECOND=1000 RATE_LIMIT_BURST=2000 cho api-gateway lúc đo.")


# --------------------------------------------------------------------------- main


def main():
    ap = argparse.ArgumentParser(description="Kiểm tra UAT tự động (bảo mật + hiệu năng)")
    ap.add_argument("mode", choices=["security", "perf", "all"])
    ap.add_argument("--report", help="ghi kết quả Markdown ra file này")
    args = ap.parse_args()
    if not ADMIN_PASSWORD:
        sys.exit("Thiếu ADMIN_PASSWORD")
    if not DEMO_PASSWORD:
        sys.exit("Thiếu DEMO_PASSWORD (mật khẩu tài khoản demo đã dùng khi chạy seed_demo.py)")
    rep = Report()
    if args.mode in ("security", "all"):
        security(rep)
    if args.mode in ("perf", "all"):
        perf(rep)
    if args.report:
        os.makedirs(os.path.dirname(os.path.abspath(args.report)), exist_ok=True)
        with open(args.report, "w", encoding="utf-8") as f:
            f.write(rep.markdown())
        print(f"\nĐã ghi {args.report}")
    failed = rep.failed()
    print(f"\nKết quả: {len(rep.items) + len(rep.perf) - len(failed)} đạt, {len(failed)} không đạt")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
