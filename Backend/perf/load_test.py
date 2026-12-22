"""Đo thời gian phản hồi inventory-service (T51, SRS mục 8: p95 <= 500 ms; tra tồn 1 SP mọi kho <= 1 s).

Chỉ dùng thư viện chuẩn. Gọi thẳng cổng service với header như gateway gắn (giống test W8), trên tenant riêng
đã nạp perf/inventory-perf-seed.sql.

    PYTHONIOENCODING=utf-8 python perf/load_test.py --base http://localhost:8083 --tenant perf \
        --internal-key <INTERNAL_API_KEY> --users 20 --seconds 60

Mỗi "người dùng" là 1 luồng gửi theo tỉ lệ trong scenarios() (--think: nghỉ giữa 2 request); cuối cùng in p50 / p95 / p99 / max theo API.
"""
import argparse
import json
import random
import threading
import time
import urllib.error
import urllib.request
import uuid
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor

PRODUCTS = 5000      # khớp inventory-perf-seed.sql
SERIAL_PRODUCTS = 1000
SERIALS = 200000
WAREHOUSES = 20


def scenarios(rnd):
    """(tên, trọng số, hàm sinh (method, path, body, internal?))."""
    def wh():
        return rnd.randint(1, WAREHOUSES)

    def prod():
        return rnd.randint(1, PRODUCTS)

    return [
        ("GET /stocks/products/{id} (1 SP mọi kho)", 25,
         lambda: ("GET", f"/api/v1/stocks/products/{prod()}", None, False)),
        ("GET /stocks?warehouseId", 15,
         lambda: ("GET", f"/api/v1/stocks?warehouseId={wh()}&page={rnd.randint(0, 50)}&size=20", None, False)),
        ("GET /stocks?productId", 5,
         lambda: ("GET", f"/api/v1/stocks?productId={prod()}", None, False)),
        ("GET /stocks/serials/{serial}", 10,
         lambda: ("GET", f"/api/v1/stocks/serials/PF-SN-{rnd.randint(1, SERIALS):07d}", None, False)),
        ("GET /stocks/items?warehouseId&q", 5,
         lambda: ("GET", f"/api/v1/stocks/items?warehouseId={wh()}&q=SN-00{rnd.randint(10, 99)}", None, False)),
        ("GET /stocks/low?warehouseId", 5,
         lambda: ("GET", f"/api/v1/stocks/low?warehouseId={wh()}", None, False)),
        ("GET /stocks/movements?warehouseId", 10,
         lambda: ("GET", f"/api/v1/stocks/movements?warehouseId={wh()}&page={rnd.randint(0, 20)}", None, False)),
        ("GET /stocks/movements?productId", 5,
         lambda: ("GET", f"/api/v1/stocks/movements?productId={prod()}", None, False)),
        ("GET /holds?warehouseId", 5,
         lambda: ("GET", f"/api/v1/holds?warehouseId={wh()}", None, False)),
        ("GET /warehouses", 5,
         lambda: ("GET", "/api/v1/warehouses", None, False)),
        ("POST /internal/stock/check", 5,
         lambda: ("POST", "/internal/stock/check",
                  {"warehouseId": wh(), "items": [{"productId": prod(), "qty": 3}]}, True)),
        ("POST /internal/stock/receive (ghi)", 5,
         lambda: ("POST", "/internal/stock/receive",
                  {"warehouseId": wh(), "refType": "RECEIPT", "refId": rnd.randint(900000, 999999), "userId": 1,
                   "lines": [{"productId": rnd.randint(SERIAL_PRODUCTS + 1, PRODUCTS), "qty": 1,
                              "unitCost": 100000}]}, True)),
    ]


def percentile(sorted_values, p):
    if not sorted_values:
        return 0.0
    k = (len(sorted_values) - 1) * p / 100
    lo, hi = int(k), min(int(k) + 1, len(sorted_values) - 1)
    return sorted_values[lo] + (sorted_values[hi] - sorted_values[lo]) * (k - lo)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://localhost:8083")
    ap.add_argument("--tenant", default="perf")
    ap.add_argument("--internal-key", required=True)
    ap.add_argument("--users", type=int, default=20)
    ap.add_argument("--seconds", type=int, default=60)
    ap.add_argument("--warmup", type=int, default=10, help="giây chạy nóng JVM, không tính vào kết quả")
    ap.add_argument("--think", type=int, default=0, help="ms nghỉ giữa 2 request của 1 người (0 = gửi liên tục)")
    args = ap.parse_args()

    user_headers = {  # quản lý xem mọi kho (giống gateway gắn từ JWT)
        "X-Tenant-Id": args.tenant, "X-User-Id": "1", "X-User-Name": "perf", "X-User-Roles": "MANAGER",
        "X-All-Warehouses": "true", "Content-Type": "application/json",
    }
    lock = threading.Lock()
    samples = defaultdict(list)
    errors = defaultdict(lambda: defaultdict(int))
    measuring = threading.Event()

    def worker(seed, stop_at):
        rnd = random.Random(seed)
        sc = scenarios(rnd)
        names = [s[0] for s in sc]
        weights = [s[1] for s in sc]
        gens = {s[0]: s[2] for s in sc}
        while time.time() < stop_at:
            name = rnd.choices(names, weights)[0]
            method, path, body, internal = gens[name]()
            headers = dict(user_headers)
            if internal:
                headers["X-Internal-Key"] = args.internal_key
                headers["Idempotency-Key"] = str(uuid.uuid4())
            data = json.dumps(body).encode() if body is not None else None
            req = urllib.request.Request(args.base + path, data=data, headers=headers, method=method)
            t0 = time.perf_counter()
            try:
                with urllib.request.urlopen(req, timeout=30) as r:
                    r.read()
                    status = r.status
            except urllib.error.HTTPError as e:
                e.read()
                status = e.code
            except Exception as e:  # noqa: BLE001 – ghi lại mọi lỗi mạng
                status = type(e).__name__
            ms = (time.perf_counter() - t0) * 1000
            if measuring.is_set():
                with lock:
                    samples[name].append(ms)
                    if status != 200:
                        errors[name][status] += 1
            if args.think:
                time.sleep(rnd.uniform(0.5, 1.5) * args.think / 1000)

    stop_at = time.time() + args.warmup + args.seconds
    with ThreadPoolExecutor(args.users) as ex:
        futures = [ex.submit(worker, i, stop_at) for i in range(args.users)]
        time.sleep(args.warmup)
        measuring.set()
        started = time.time()
        for f in futures:
            f.result()
    elapsed = time.time() - started

    total = sum(len(v) for v in samples.values())
    print(f"{args.users} luồng · nghỉ {args.think} ms · {elapsed:.0f} s · {total} request · {total / elapsed:.0f} req/s")
    print(f"{'API':45} {'n':>6} {'p50':>7} {'p95':>7} {'p99':>7} {'max':>7}  lỗi")
    all_ms = []
    for name, _, _ in scenarios(random.Random()):
        v = sorted(samples.get(name, []))
        all_ms += v
        err = dict(errors.get(name, {}))
        print(f"{name:45} {len(v):6} {percentile(v, 50):7.0f} {percentile(v, 95):7.0f} "
              f"{percentile(v, 99):7.0f} {(v[-1] if v else 0):7.0f}  {err or ''}")
    all_ms.sort()
    print(f"{'TẤT CẢ':45} {len(all_ms):6} {percentile(all_ms, 50):7.0f} {percentile(all_ms, 95):7.0f} "
          f"{percentile(all_ms, 99):7.0f} {(all_ms[-1] if all_ms else 0):7.0f}")


if __name__ == "__main__":
    main()
