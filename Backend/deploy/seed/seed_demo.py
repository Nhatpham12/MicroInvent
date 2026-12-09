#!/usr/bin/env python3
"""
Nạp dữ liệu demo 3 kho cho MicroInvent (T52) – gọi API thật qua api-gateway nên mọi nghiệp vụ, sự kiện RabbitMQ,
tồn kho, read model báo cáo và nhật ký thao tác đều sinh ra đúng như người dùng thao tác.

Chạy (trên VPS, trong thư mục Backend):
    docker compose -p microinvent-prod -f docker-compose.yml -f docker-compose.prod.yml --profile seed run --rm seed
Hoặc trực tiếp (Python 3.9+, không cần thư viện ngoài):
    GATEWAY_URL=http://localhost:8080 ADMIN_PASSWORD=... python3 deploy/seed/seed_demo.py

Chạy lại an toàn: kho / danh mục / người dùng đã có (theo mã) thì bỏ qua; phiếu nhập/xuất demo đánh nhãn
"[demo-seed] #i" trong ghi chú – đã có thì không tạo lại, dở dang (nháp / chờ xác nhận) thì làm tiếp.

Biến môi trường:
    GATEWAY_URL      mặc định http://api-gateway:8080
    TENANT           mặc định tigernet
    ADMIN_USERNAME   mặc định admin
    ADMIN_PASSWORD   bắt buộc (= BOOTSTRAP_ADMIN_PASSWORD lúc deploy)
    DEMO_PASSWORD    bắt buộc, mật khẩu chung cho mọi tài khoản demo (deploy.sh init sinh ngẫu nhiên)
    WAIT_SECONDS     chờ gateway + service sẵn sàng tối đa bao lâu, mặc định 600
"""
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timedelta

GATEWAY = os.environ.get("GATEWAY_URL", "http://api-gateway:8080").rstrip("/")
TENANT = os.environ.get("TENANT", "tigernet")
ADMIN_USERNAME = os.environ.get("ADMIN_USERNAME", "admin")
ADMIN_PASSWORD = os.environ.get("ADMIN_PASSWORD", "")
DEMO_PASSWORD = os.environ.get("DEMO_PASSWORD", "")
WAIT_SECONDS = int(os.environ.get("WAIT_SECONDS", "600"))
MARK = "[demo-seed]"

# --------------------------------------------------------------------------- dữ liệu demo

WAREHOUSES = [
    {"code": "HN01", "name": "Kho Hà Nội", "type": "MAIN", "address": "12 Duy Tân, Cầu Giấy", "province": "Hà Nội",
     "phone": "02438123456", "email": "kho.hn@tigernet.vn", "color": "#2563EB"},
    {"code": "DN01", "name": "Kho Đà Nẵng", "type": "BRANCH", "address": "45 Nguyễn Văn Linh, Hải Châu",
     "province": "Đà Nẵng", "phone": "02363123456", "email": "kho.dn@tigernet.vn", "color": "#16A34A"},
    {"code": "HCM01", "name": "Kho TP. Hồ Chí Minh", "type": "BRANCH", "address": "88 Cộng Hòa, Tân Bình",
     "province": "TP. Hồ Chí Minh", "phone": "02838123456", "email": "kho.hcm@tigernet.vn", "color": "#EA580C"},
]

GROUPS = [
    ("MANG", "Thiết bị mạng", "Router, switch, access point"),
    ("CAMERA", "Camera an ninh", "Camera IP, đầu ghi"),
    ("PHUKIEN", "Phụ kiện", "Cáp, đầu nối, nguồn"),
    ("MAYTINH", "Máy tính", "Laptop, mini PC"),
]

# code, tên, nhóm, đvt, giá nhập, giá bán, giá thuê/ngày, ngưỡng tồn, có serial, bảo hành (tháng)
PRODUCTS = [
    ("RT-AX55", "Router WiFi 6 AX1800", "MANG", "Cái", 950000, 1290000, 30000, 10, False, 24),
    ("SW-08G", "Switch 8 cổng Gigabit", "MANG", "Cái", 380000, 550000, 15000, 15, False, 24),
    ("SW-24P", "Switch PoE 24 cổng", "MANG", "Cái", 3200000, 4290000, 80000, 3, False, 36),
    ("AP-C6", "Access Point ốp trần WiFi 6", "MANG", "Cái", 1450000, 1990000, 40000, 8, False, 24),
    ("CAM-2MP", "Camera IP 2MP trong nhà", "CAMERA", "Cái", 420000, 650000, 20000, 20, False, 12),
    ("CAM-4MP-OUT", "Camera IP 4MP ngoài trời", "CAMERA", "Cái", 890000, 1350000, 35000, 10, False, 24),
    ("NVR-8CH", "Đầu ghi hình 8 kênh", "CAMERA", "Cái", 1650000, 2390000, 50000, 4, False, 24),
    ("CAP-CAT6", "Cáp mạng Cat6 (cuộn 305m)", "PHUKIEN", "Cuộn", 1350000, 1790000, None, 5, False, 0),
    ("RJ45-100", "Đầu RJ45 (hộp 100 cái)", "PHUKIEN", "Hộp", 90000, 150000, None, 20, False, 0),
    ("ADP-12V2A", "Nguồn adapter 12V 2A", "PHUKIEN", "Cái", 45000, 85000, None, 30, False, 6),
    ("UPS-1K", "Bộ lưu điện UPS 1000VA", "PHUKIEN", "Cái", 1750000, 2450000, 60000, 3, False, 24),
    ("LAP-TP14", "Laptop văn phòng 14 inch", "MAYTINH", "Cái", 14500000, 17990000, 350000, 2, True, 12),
    ("MINIPC-N100", "Mini PC N100 16GB/512GB", "MAYTINH", "Cái", 5200000, 6890000, 150000, 2, True, 12),
]

SUPPLIERS = [
    {"code": "NCC-TPL", "name": "Công ty TNHH Phân phối Thiết bị mạng TPL", "taxCode": "0101234567",
     "address": "25 Láng Hạ, Đống Đa, Hà Nội", "phoneFax": "0243 556 7788", "email": "sales@tpl.example.vn",
     "bankAccountNo": "0011002233445", "bankAccountName": "CONG TY TPL", "bankName": "Vietcombank"},
    {"code": "NCC-ANVIET", "name": "Công ty CP An ninh Việt", "taxCode": "0309876543",
     "address": "102 Điện Biên Phủ, Bình Thạnh, TP.HCM", "phoneFax": "028 3899 1122",
     "email": "order@anviet.example.vn", "bankAccountNo": "1903 4455 6677", "bankAccountName": "CTCP AN NINH VIET",
     "bankName": "Techcombank"},
    {"code": "NCC-MTS", "name": "Công ty TNHH Máy tính Sao Mai", "taxCode": "0401122334",
     "address": "9 Lê Duẩn, Hải Châu, Đà Nẵng", "phoneFax": "0236 3777 999", "email": "info@saomai.example.vn"},
]

CUSTOMERS = [
    {"code": "KH-MINHPHAT", "name": "Công ty TNHH Minh Phát", "customerType": "BUSINESS", "taxCode": "0105556667",
     "address": "Hoàng Mai, Hà Nội", "phone": "0912345678", "email": "ketoan@minhphat.example.vn"},
    {"code": "KH-HOANGGIA", "name": "Khách sạn Hoàng Gia", "customerType": "BUSINESS", "taxCode": "0402233445",
     "address": "Sơn Trà, Đà Nẵng", "phone": "0935111222", "email": "it@hoanggia.example.vn"},
    {"code": "KH-SAIGONTECH", "name": "Công ty CP Sài Gòn Tech", "customerType": "BUSINESS",
     "taxCode": "0317778889", "address": "Quận 7, TP.HCM", "phone": "0909888777",
     "email": "mua-hang@sgtech.example.vn"},
    {"code": "KH-NGUYENVANA", "name": "Nguyễn Văn An", "customerType": "RETAIL", "address": "Cầu Giấy, Hà Nội",
     "phone": "0987654321"},
    {"code": "KH-TRANTHIB", "name": "Trần Thị Bình", "customerType": "RETAIL", "address": "Thủ Đức, TP.HCM",
     "phone": "0977123456"},
]

# username, họ tên, vai trò, mã kho (None = vai trò xem mọi kho)
USERS = [
    ("quanly", "Lê Quản Lý", "MANAGER", None),
    ("ketoan", "Phạm Kế Toán", "ACCOUNTANT", None),
    ("thukho.hn", "Thủ kho Hà Nội", "STOREKEEPER", "HN01"),
    ("banhang.hn", "Bán hàng Hà Nội", "SALES", "HN01"),
    ("thukho.dn", "Thủ kho Đà Nẵng", "STOREKEEPER", "DN01"),
    ("banhang.dn", "Bán hàng Đà Nẵng", "SALES", "DN01"),
    ("thukho.hcm", "Thủ kho TP.HCM", "STOREKEEPER", "HCM01"),
    ("banhang.hcm", "Bán hàng TP.HCM", "SALES", "HCM01"),
]

# Nhập kho theo kho: (NCC, số ngày trước hôm nay, [(mã SP, số lượng)])
RECEIPTS = {
    "HN01": [("NCC-TPL", 25, [("RT-AX55", 40), ("SW-08G", 60), ("SW-24P", 8), ("AP-C6", 25), ("CAP-CAT6", 15)]),
             ("NCC-ANVIET", 18, [("CAM-2MP", 80), ("CAM-4MP-OUT", 30), ("NVR-8CH", 10), ("ADP-12V2A", 100)]),
             ("NCC-MTS", 6, [("LAP-TP14", 5), ("MINIPC-N100", 4), ("UPS-1K", 6), ("RJ45-100", 40)])],
    "DN01": [("NCC-TPL", 22, [("RT-AX55", 20), ("SW-08G", 30), ("AP-C6", 12), ("CAP-CAT6", 6)]),
             ("NCC-MTS", 4, [("LAP-TP14", 3), ("MINIPC-N100", 2), ("UPS-1K", 2), ("ADP-12V2A", 40)])],
    "HCM01": [("NCC-ANVIET", 20, [("CAM-2MP", 60), ("CAM-4MP-OUT", 25), ("NVR-8CH", 6), ("ADP-12V2A", 80)]),
              ("NCC-TPL", 2, [("RT-AX55", 30), ("SW-08G", 25), ("SW-24P", 4), ("AP-C6", 14), ("RJ45-100", 25)])],
}

# Bán hàng: (khách, [(mã SP, số lượng)], số tiền khách trả ngay theo % tổng – None = chưa trả, công nợ)
EXPORTS = {
    "HN01": [("KH-MINHPHAT", [("RT-AX55", 12), ("SW-08G", 20), ("CAP-CAT6", 4)], 100),
             ("KH-NGUYENVANA", [("CAM-2MP", 4), ("NVR-8CH", 1), ("ADP-12V2A", 4)], 100),
             ("KH-MINHPHAT", [("SW-24P", 6), ("AP-C6", 20), ("LAP-TP14", 2)], 40),
             ("KH-NGUYENVANA", [("CAM-4MP-OUT", 26)], None)],
    "DN01": [("KH-HOANGGIA", [("AP-C6", 10), ("SW-08G", 8), ("RT-AX55", 6)], 50),
             ("KH-HOANGGIA", [("UPS-1K", 2), ("MINIPC-N100", 1)], None)],
    "HCM01": [("KH-SAIGONTECH", [("CAM-2MP", 30), ("CAM-4MP-OUT", 10), ("NVR-8CH", 3)], 100),
              ("KH-TRANTHIB", [("RT-AX55", 2), ("CAM-2MP", 2)], 100),
              ("KH-SAIGONTECH", [("SW-24P", 3), ("AP-C6", 12), ("RJ45-100", 22)], None)],
}


# --------------------------------------------------------------------------- HTTP

class ApiError(Exception):
    def __init__(self, status, body):
        super().__init__(f"HTTP {status}: {body}")
        self.status = status
        self.body = body


class Api:
    def __init__(self, base, tenant):
        self.base = base
        self.tenant = tenant
        self.token = None

    def call(self, method, path, body=None, params=None, retries=6, headers=None):
        url = self.base + path
        if params:
            url += "?" + urllib.parse.urlencode({k: v for k, v in params.items() if v is not None})
        data = None if body is None else json.dumps(body).encode("utf-8")
        headers = {"Accept": "application/json", "X-Tenant-Id": self.tenant, **(headers or {})}
        if data is not None:
            headers["Content-Type"] = "application/json"
        if self.token:
            headers["Authorization"] = "Bearer " + self.token
        for attempt in range(retries):
            req = urllib.request.Request(url, data=data, method=method, headers=headers)
            try:
                with urllib.request.urlopen(req, timeout=60) as resp:
                    raw = resp.read().decode("utf-8")
                    payload = json.loads(raw) if raw else {}
                    return payload.get("data", payload)
            except urllib.error.HTTPError as e:
                raw = e.read().decode("utf-8", "replace")
                # 429 = rate limit gateway; 503 = service chưa đăng ký Eureka xong → request chưa tới service, thử lại.
                # 502/504 có thể xảy ra SAU khi service đã ghi dữ liệu → chỉ thử lại với GET/PUT (lặp lại không sao),
                # hoặc POST có Idempotency-Key.
                safe = method in ("GET", "PUT") or "Idempotency-Key" in headers
                if (e.code in (429, 503) or (safe and e.code in (502, 504))) and attempt < retries - 1:
                    time.sleep(1.5 * (attempt + 1))
                    continue
                raise ApiError(e.code, raw) from None
            except urllib.error.URLError:
                if attempt < retries - 1:
                    time.sleep(2 * (attempt + 1))
                    continue
                raise
        raise RuntimeError("unreachable")

    def get(self, path, **params):
        return self.call("GET", path, params=params)

    def post(self, path, body=None, headers=None):
        return self.call("POST", path, body if body is not None else {}, headers=headers)

    def put(self, path, body):
        return self.call("PUT", path, body)


def rows(result):
    """List thẳng hoặc PageResponse {content: [...]}."""
    if isinstance(result, dict):
        return result.get("content") or []
    return result or []


def log(msg):
    print(msg, flush=True)


# --------------------------------------------------------------------------- các bước

def wait_ready(api):
    """Chờ tới khi đăng nhập được và các service chính trả lời qua gateway (sau docker compose up)."""
    deadline = time.time() + WAIT_SECONDS
    probes = ["/api/v1/warehouses", "/api/v1/product-groups", "/api/v1/suppliers", "/api/v1/receipts",
              "/api/v1/exports", "/api/v1/users", "/api/v1/dashboard"]
    last = None
    while time.time() < deadline:
        try:
            if api.token is None:
                login(api)
            for p in probes:
                api.call("GET", p, params={"size": 1}, retries=1)
            return
        except ApiError as e:
            last = e
            if e.status in (400, 401) and api.token is None and "khóa" not in e.body:
                # Sai mật khẩu thì chờ cũng vô ích
                if e.status == 401 or "mật khẩu" in e.body.lower():
                    sys.exit(f"Đăng nhập {ADMIN_USERNAME} thất bại: {e.body}")
        except (urllib.error.URLError, OSError) as e:
            last = e
        time.sleep(5)
    sys.exit(f"Hệ thống chưa sẵn sàng sau {WAIT_SECONDS}s: {last}")


def login(api, username=ADMIN_USERNAME, password=ADMIN_PASSWORD):
    res = api.call("POST", "/api/v1/auth/login", {"username": username, "password": password}, retries=1)
    api.token = res["accessToken"]
    return api


def as_user(username):
    """Phiếu nhập/xuất chỉ thủ kho / bán hàng / quản lý thao tác được (ADMIN không có quyền nghiệp vụ kho), nên
    script đăng nhập đúng người – nhật ký thao tác cũng ghi đúng người như khi demo thật."""
    try:
        return login(Api(GATEWAY, TENANT), username, DEMO_PASSWORD)
    except ApiError as e:
        sys.exit(f"Không đăng nhập được {username} bằng DEMO_PASSWORD ({e}). Tài khoản đã có từ trước với mật khẩu "
                 f"khác? Đặt lại mật khẩu trong màn Người dùng hoặc đặt DEMO_PASSWORD đúng.")


def by_code(items, code):
    for it in items:
        if str(it.get("code", "")).lower() == code.lower():
            return it
    return None


def seed_warehouses(api):
    ids = {}
    for w in WAREHOUSES:
        found = by_code(rows(api.get("/api/v1/warehouses", q=w["code"], size=50)), w["code"])
        if found is None:
            found = api.post("/api/v1/warehouses", {**w, "note": MARK})
            log(f"  + kho {w['code']} (id {found['id']})")
        ids[w["code"]] = found["id"]
    return ids


def seed_groups(api):
    ids = {}
    existing = rows(api.get("/api/v1/product-groups"))
    for code, name, desc in GROUPS:
        found = by_code(existing, code)
        if found is None:
            found = api.post("/api/v1/product-groups", {"code": code, "name": name, "description": desc})
            log(f"  + nhóm {code}")
        ids[code] = found["id"]
    return ids


def seed_products(api, group_ids):
    prods = {}
    for code, name, group, unit, p_in, p_out, rent, min_stock, serial, warranty in PRODUCTS:
        found = by_code(rows(api.get("/api/v1/products", keyword=code, size=50)), code)
        if found is None:
            found = api.post("/api/v1/products", {
                "code": code, "name": name, "groupId": group_ids[group], "unit": unit,
                "defaultPriceIn": p_in, "defaultPriceOut": p_out, "defaultRentPricePerDay": rent,
                "minStock": min_stock, "hasSerial": serial, "warrantyMonths": warranty,
                "description": f"Sản phẩm demo {MARK}"})
            log(f"  + sản phẩm {code}")
        prods[code] = {"id": found["id"], "priceIn": p_in, "priceOut": p_out, "serial": serial}
    return prods


def seed_partners(api, path, items, label):
    ids = {}
    for item in items:
        found = by_code(rows(api.get(path, keyword=item["code"], size=50)), item["code"])
        if found is None:
            found = api.post(path, {**item, "note": MARK})
            log(f"  + {label} {item['code']}")
        ids[item["code"]] = found["id"]
    return ids


def seed_users(api, wh_ids):
    for username, full_name, role, wh in USERS:
        existing = rows(api.get("/api/v1/users", keyword=username, size=50))
        if any(u.get("username", "").lower() == username for u in existing):
            continue
        body = {"username": username, "email": f"{username}@tigernet.vn", "fullName": full_name, "role": role,
                "password": DEMO_PASSWORD}
        if wh:
            body["warehouses"] = [{"warehouseId": wh_ids[wh], "canWrite": True}]
            body["defaultWarehouseId"] = wh_ids[wh]
        api.post("/api/v1/users", body)
        log(f"  + người dùng {username} ({role}{' – ' + wh if wh else ''})")


def warehouse_user(role_prefix, wh):
    return f"{role_prefix}.{wh[:-2].lower()}"  # HN01 -> thukho.hn, HCM01 -> thukho.hcm


def demo_docs(api, path, warehouse_id):
    """Phiếu demo đã có của kho, theo nhãn "[demo-seed] #i" trong ghi chú → {i: phiếu}."""
    found = {}
    for doc in rows(api.get(path, warehouseId=warehouse_id, size=100)):
        note = doc.get("note") or ""
        if MARK in note and "#" in note:
            try:
                found[int(note.rsplit("#", 1)[1])] = doc
            except ValueError:
                pass
    return found


def wait_until(check, what, timeout=120):
    """Tồn kho / giữ hàng cập nhật bất đồng bộ qua RabbitMQ – chờ tới khi check() đúng."""
    deadline = time.time() + timeout
    while time.time() < deadline:
        if check():
            return
        time.sleep(1)
    sys.exit(f"Quá {timeout}s vẫn chưa thấy {what} (RabbitMQ / inventory-service có chạy không?)")


def seed_receipts(wh_ids, prods, supplier_ids):
    serial_seq = 0
    for wh, receipts in RECEIPTS.items():
        api = as_user(warehouse_user("thukho", wh))
        existing = demo_docs(api, "/api/v1/receipts", wh_ids[wh])
        for i, (supplier, days_ago, lines) in enumerate(receipts, 1):
            body_lines = []
            for code, qty in lines:
                p = prods[code]
                line = {"productId": p["id"], "qty": qty, "unitPrice": p["priceIn"]}
                if p["serial"]:
                    line["serials"] = [f"{code}-{wh}-{i}{n:03d}" for n in range(1, qty + 1)]
                body_lines.append(line)
            r = existing.get(i)
            if r is None:
                date = (datetime.now() - timedelta(days=days_ago)).replace(hour=9, minute=0, second=0, microsecond=0)
                r = api.post("/api/v1/receipts", {
                    "warehouseId": wh_ids[wh], "sourceType": "SUPPLIER", "supplierId": supplier_ids[supplier],
                    "receiptDate": date.strftime("%Y-%m-%dT%H:%M:%S"), "vatRate": "10",
                    "contractNo": f"HD-{wh}-{i:02d}", "note": f"Nhập hàng demo {MARK} #{i}", "lines": body_lines})
            if r.get("status") == "DRAFT":
                r = api.post(f"/api/v1/receipts/{r['id']}/confirm")
                log(f"  + phiếu nhập {r.get('code', r['id'])} kho {wh} ({len(lines)} dòng) – đã xác nhận")
            else:
                log(f"  = phiếu nhập {r.get('code', r['id'])} kho {wh} đã có ({r.get('status')})")


def available(api, warehouse_id):
    return {b["productId"]: b["available"]
            for b in rows(api.get("/api/v1/stocks", warehouseId=warehouse_id, size=200))}


def available_serials(api, warehouse_id, product_id, qty):
    stock = api.get("/api/v1/stocks/items", warehouseId=warehouse_id, productId=product_id, status="AVAILABLE",
                    size=qty)
    return [s["serial"] for s in rows(stock)][:qty]


def seed_exports(wh_ids, prods, customer_ids):
    accountant = as_user("ketoan")
    for wh, exports in EXPORTS.items():
        sales = as_user(warehouse_user("banhang", wh))
        keeper = as_user(warehouse_user("thukho", wh))
        wid = wh_ids[wh]
        existing = demo_docs(keeper, "/api/v1/exports", wid)

        # Phiếu nhập vừa xác nhận cộng tồn bất đồng bộ: chờ đủ hàng cho mọi phiếu xuất chưa tạo của kho
        need = {}
        for i, (_, lines, _) in enumerate(exports, 1):
            if i not in existing:
                for code, qty in lines:
                    need[prods[code]["id"]] = need.get(prods[code]["id"], 0) + qty
        if need:
            wait_until(lambda: all(available(keeper, wid).get(pid, 0) >= q for pid, q in need.items()),
                       f"đủ tồn kho {wh} sau phiếu nhập")

        for i, (customer, lines, paid_pct) in enumerate(exports, 1):
            slip = existing.get(i)
            created = slip is None
            if created:
                body_lines = []
                for code, qty in lines:
                    p = prods[code]
                    line = {"productId": p["id"], "qty": qty}
                    if p["serial"]:
                        line["serials"] = available_serials(keeper, wid, p["id"], qty)
                    body_lines.append(line)
                slip = sales.post("/api/v1/exports", {
                    "warehouseId": wid, "exportType": "SALE", "customerId": customer_ids[customer],
                    "deliveryMethod": "PICKUP", "vatRate": "10",
                    "dueDate": (datetime.now() + timedelta(days=30)).strftime("%Y-%m-%d"),
                    "note": f"Bán hàng demo {MARK} #{i}", "lines": body_lines})
            sid = slip["id"]
            if slip["status"] == "PENDING":
                # Giữ hàng chạy bất đồng bộ (sales → inventory): chờ stockReserved rồi mới xác nhận
                wait_until(lambda: keeper.get(f"/api/v1/exports/{sid}").get("stockReserved"),
                           f"giữ hàng cho phiếu xuất {slip.get('code', sid)}", timeout=60)
                slip = keeper.post(f"/api/v1/exports/{sid}/confirm")
            if slip["status"] == "CONFIRMED":
                slip = keeper.post(f"/api/v1/exports/{sid}/export")
            msg = f"  {'+' if created else '='} phiếu xuất {slip.get('code', sid)} kho {wh} ({slip['status']})"
            total = float(slip.get("totalAmount") or 0)
            paid = float(slip.get("paidAmount") or 0)
            if paid_pct and total and paid == 0:
                amount = round(total * paid_pct / 100)
                transfer = paid_pct == 100
                accountant.post("/api/v1/payments", {
                    "refType": "EXPORT_SLIP", "refId": sid, "direction": "IN", "amount": amount,
                    "method": "BANK_TRANSFER" if transfer else "CASH",
                    "bankRef": f"FT{datetime.now():%y%m%d}{sid:05d}" if transfer else None,
                    "note": f"Thanh toán demo {MARK}"}, headers={"Idempotency-Key": f"demo-seed-{sid}"})
                msg += f", khách trả {paid_pct}%"
            elif not paid_pct and created:
                msg += ", công nợ"
            log(msg)


def main():
    if not ADMIN_PASSWORD:
        sys.exit("Thiếu ADMIN_PASSWORD (mật khẩu tài khoản ADMIN, = BOOTSTRAP_ADMIN_PASSWORD).")
    if not DEMO_PASSWORD:
        sys.exit("Thiếu DEMO_PASSWORD (mật khẩu chung các tài khoản demo). Chạy ./deploy/deploy.sh init hoặc đặt trong .env.")
    api = Api(GATEWAY, TENANT)
    log(f"Chờ hệ thống tại {GATEWAY} (tenant {TENANT})...")
    wait_ready(api)
    log("1/6 Kho")
    wh_ids = seed_warehouses(api)
    log("2/6 Nhóm sản phẩm + sản phẩm")
    prods = seed_products(api, seed_groups(api))
    log("3/6 Nhà cung cấp + khách hàng")
    supplier_ids = seed_partners(api, "/api/v1/suppliers", SUPPLIERS, "NCC")
    customer_ids = seed_partners(api, "/api/v1/customers", CUSTOMERS, "khách")
    log("4/6 Người dùng demo")
    seed_users(api, wh_ids)
    log("5/6 Phiếu nhập (đã xác nhận → cộng tồn)")
    seed_receipts(wh_ids, prods, supplier_ids)
    log("6/6 Phiếu xuất bán (xác nhận + xuất kho) + thanh toán")
    seed_exports(wh_ids, prods, customer_ids)
    log("")
    log("Xong. Tài khoản demo (mật khẩu chung = DEMO_PASSWORD):")
    for username, _, role, wh in USERS:
        log(f"  {username:<12} {role:<12} {wh or 'mọi kho'}")


if __name__ == "__main__":
    try:
        main()
    except ApiError as e:
        sys.exit(f"Lỗi API: {e}")
