#!/usr/bin/env python3
"""
UAT phần Quân (T51 – W10): gọi API thật qua api-gateway cho kho, phiếu nhập, giữ hàng, hàng hỏng, chuyển kho,
kiểm kê, phiếu xuất, đổi trả, cho thuê; thử các ca lỗi (400 / 401 / 403 / 404 / 409) và kiểm mỗi thao tác ghi có
dòng Nhật ký thao tác (audit.log → report-service).

Chạy sau khi hệ thống đã lên và đã nạp dữ liệu demo (seed_demo.py: kho HN01 / DN01, quanly, thukho.hn, banhang.hn,
thukho.dn, SP SW-08G, khách KH-NGUYENVANA). Python 3.9+, không cần thư viện ngoài:

    GATEWAY_URL=http://localhost:8080 ADMIN_PASSWORD=... DEMO_PASSWORD=... python deploy/uat/uat_quan.py \
        --report ../Docs/uat/ket-qua-uat-quan.md

Mỗi lần chạy tạo dữ liệu mới (kho tạm UATQ<giờ> rồi đóng kho, phiếu ghi chú "[uat-quan]"). Mã thoát 0 = đạt hết.
"""
import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, datetime, timedelta

GATEWAY = os.environ.get("GATEWAY_URL", "http://localhost:8080").rstrip("/")
TENANT = os.environ.get("TENANT", "tigernet")
ADMIN_PASSWORD = os.environ.get("ADMIN_PASSWORD", "")
DEMO_PASSWORD = os.environ.get("DEMO_PASSWORD", "")
TAG = "[uat-quan]"
PRODUCT = "SW-08G"
CUSTOMER = "KH-NGUYENVANA"
SUPPLIER = "NCC-TPL"


class ApiError(Exception):
    def __init__(self, status, body):
        super().__init__(f"HTTP {status}: {body[:300]}")
        self.status = status
        self.body = body


class Api:
    def __init__(self, token=None):
        self.token = token

    def call(self, method, path, body=None, params=None):
        url = GATEWAY + path
        if params:
            url += "?" + urllib.parse.urlencode(params, doseq=True)
        data = None if body is None else json.dumps(body).encode("utf-8")
        headers = {"Accept": "application/json", "X-Tenant-Id": TENANT}
        if data is not None:
            headers["Content-Type"] = "application/json"
        if self.token:
            headers["Authorization"] = "Bearer " + self.token
        for attempt in range(6):
            req = urllib.request.Request(url, data=data, method=method, headers=headers)
            try:
                with urllib.request.urlopen(req, timeout=60) as resp:
                    raw = resp.read().decode("utf-8")
                    payload = json.loads(raw) if raw else {}
                    return payload.get("data", payload) if isinstance(payload, dict) else payload
            except urllib.error.HTTPError as e:
                raw = e.read().decode("utf-8", "replace")
                if e.code == 429 and attempt < 5:  # rate limit gateway: chờ rồi gửi lại (request chưa tới service)
                    time.sleep(1.5 * (attempt + 1))
                    continue
                raise ApiError(e.code, raw) from None
        raise RuntimeError("unreachable")

    def get(self, path, **params):
        return self.call("GET", path, params=params)

    def post(self, path, body=None):
        return self.call("POST", path, {} if body is None else body)

    def put(self, path, body):
        return self.call("PUT", path, body)

    def patch(self, path, body):
        return self.call("PATCH", path, body)

    def delete(self, path):
        return self.call("DELETE", path)


def login(username, password):
    res = Api().call("POST", "/api/v1/auth/login", {"username": username, "password": password})
    return Api(res["accessToken"])


def rows(result):
    return result.get("content") or [] if isinstance(result, dict) else result or []


def find_code(items, code):
    return next((x for x in items if str(x.get("code", "")).lower() == code.lower()), None)


# --------------------------------------------------------------------------- ghi kết quả

results = []  # (nhóm, mục, đạt?, ghi chú)


def check(group, name, ok, note=""):
    results.append((group, name, bool(ok), note))
    print(f"[{'ĐẠT' if ok else 'LỖI'}] {group} – {name}{' – ' + note if note else ''}", flush=True)
    return ok


def expect_error(group, name, status, fn, code=None):
    """Gọi fn, mong đợi HTTP status (và mã lỗi code nếu có)."""
    try:
        fn()
    except ApiError as e:
        got_code = None
        try:
            got_code = json.loads(e.body).get("code") or json.loads(e.body).get("error", {}).get("code")
        except (ValueError, AttributeError):
            pass
        ok = e.status == status and (code is None or code in e.body)
        return check(group, name, ok, f"HTTP {e.status} {got_code or ''}".strip())
    return check(group, name, False, f"mong đợi {status}, nhận 2xx")


def step(group, name, fn):
    """Thao tác đúng phải thành công; trả kết quả (None nếu lỗi)."""
    try:
        res = fn()
        check(group, name, True)
        return res
    except ApiError as e:
        check(group, name, False, str(e))
        return None


# --------------------------------------------------------------------------- kịch bản

def confirm_blocked(g, why, api, warehouse, supplier, product):
    """Lập phiếu nhập nháp ở kho bị chặn → xác nhận phải 409, rồi hủy phiếu nháp."""
    draft = step(g, f"Lập phiếu nhập nháp ở {why}", lambda: api.post("/api/v1/receipts", {
        "warehouseId": warehouse, "supplierId": supplier, "note": TAG,
        "lines": [{"productId": product, "qty": 1, "unitPrice": 1}]}))
    if draft:
        expect_error(g, f"Xác nhận phiếu nhập ở {why} → 409", 409,
                     lambda: api.post(f"/api/v1/receipts/{draft['id']}/confirm"))
        step(g, "Hủy phiếu nháp", lambda: api.post(f"/api/v1/receipts/{draft['id']}/cancel"))


def run():
    admin = login("admin", ADMIN_PASSWORD)
    ql = login("quanly", DEMO_PASSWORD)
    tk_hn = login("thukho.hn", DEMO_PASSWORD)
    bh_hn = login("banhang.hn", DEMO_PASSWORD)
    tk_dn = login("thukho.dn", DEMO_PASSWORD)

    whs = rows(admin.get("/api/v1/warehouses", size=100))
    hn, dn = find_code(whs, "HN01")["id"], find_code(whs, "DN01")["id"]
    product = find_code(rows(admin.get("/api/v1/products", q=PRODUCT, size=20)), PRODUCT)["id"]
    customer = find_code(rows(admin.get("/api/v1/customers", q=CUSTOMER, size=20)), CUSTOMER)["id"]
    supplier = find_code(rows(admin.get("/api/v1/suppliers", q=SUPPLIER, size=20)), SUPPLIER)["id"]
    started = datetime.now()
    expected_audit = []  # (service, action, entity)

    # ---------------- Q01 kho
    g = "Q01 Kho"
    code = "UATQ" + started.strftime("%d%H%M%S")
    wh = step(g, "ADMIN tạo kho tạm " + code, lambda: admin.post("/api/v1/warehouses", {
        "code": code, "name": "Kho UAT tạm", "type": "BRANCH", "address": "UAT", "color": "#123456"}))
    if wh:
        wid = wh["id"]
        expected_audit.append(("inventory-service", "CREATE", "WAREHOUSE"))
        step(g, "Sửa kho", lambda: admin.put(f"/api/v1/warehouses/{wid}", {
            "code": code, "name": "Kho UAT tạm (sửa)", "type": "BRANCH", "address": "UAT 2"}))
        expected_audit.append(("inventory-service", "UPDATE", "WAREHOUSE"))
        step(g, "Đặt ngưỡng tồn", lambda: admin.put(f"/api/v1/warehouses/{wid}/min-stock",
                                                    {"items": [{"productId": product, "minStock": 5}]}))
        expected_audit.append(("inventory-service", "UPDATE", "MIN_STOCK"))
        step(g, "Tạm ngưng kho", lambda: admin.patch(f"/api/v1/warehouses/{wid}/status",
                                                    {"status": "SUSPENDED", "reason": "UAT"}))
        expected_audit.append(("inventory-service", "CHANGE_STATUS", "WAREHOUSE"))
        # quanly được vào mọi kho: bị chặn vì kho tạm ngưng, không phải vì quyền kho. Phiếu nháp không đụng tồn
        # nên lập được; chặn ở bước xác nhận (cộng tồn).
        confirm_blocked(g, "kho tạm ngưng", ql, wid, supplier, product)
        st = step(g, "Đóng kho trống (close-check đạt)", lambda: admin.patch(
            f"/api/v1/warehouses/{wid}/status", {"status": "CLOSED", "reason": "UAT xong"}))
        if st:
            expected_audit.append(("inventory-service", "CHANGE_STATUS", "WAREHOUSE"))
        expect_error(g, "Mã kho trùng → 409", 409, lambda: admin.post("/api/v1/warehouses", {
            "code": code, "name": "x", "type": "BRANCH", "address": "x"}))
    expect_error(g, "Loại kho sai (enum lạ) → 400", 400, lambda: admin.post("/api/v1/warehouses", {
        "code": "X1", "name": "x", "type": "KHONG_CO", "address": "x"}))
    expect_error(g, "sort lạ → 400", 400, lambda: admin.get("/api/v1/warehouses", sort="password,asc"))
    expect_error(g, "Thủ kho tạo kho → 403", 403, lambda: tk_hn.post("/api/v1/warehouses", {
        "code": "X2", "name": "x", "type": "BRANCH", "address": "x"}))
    expect_error(g, "Kho không tồn tại → 404", 404, lambda: admin.get("/api/v1/warehouses/99999999"))
    expect_error(g, "Không token → 401", 401, lambda: Api().get("/api/v1/warehouses"))

    # ---------------- Q02 phiếu nhập
    g = "Q02 Phiếu nhập"
    rc = step(g, "Thủ kho HN tạo phiếu nhập 30 SP", lambda: tk_hn.post("/api/v1/receipts", {
        "warehouseId": hn, "supplierId": supplier, "note": TAG, "lines": [{"productId": product, "qty": 30, "unitPrice": 380000}]}))
    if rc:
        expected_audit.append(("procurement-service", "CREATE", "RECEIPT"))
        step(g, "Sửa phiếu nháp (40 SP)", lambda: tk_hn.put(f"/api/v1/receipts/{rc['id']}", {
            "warehouseId": hn, "supplierId": supplier, "note": TAG, "lines": [{"productId": product, "qty": 40, "unitPrice": 380000}]}))
        expected_audit.append(("procurement-service", "UPDATE", "RECEIPT"))
        expect_error(g, "Thủ kho DN xác nhận phiếu kho HN → 403", 403,
                     lambda: tk_dn.post(f"/api/v1/receipts/{rc['id']}/confirm"), "WAREHOUSE_FORBIDDEN")
        expect_error(g, "Thủ kho DN sửa phiếu HN sang kho DN → 403", 403, lambda: tk_dn.put(
            f"/api/v1/receipts/{rc['id']}", {"warehouseId": dn, "supplierId": supplier, "note": TAG,
                                             "lines": [{"productId": product, "qty": 1, "unitPrice": 1}]}))
        step(g, "Xác nhận → cộng tồn", lambda: tk_hn.post(f"/api/v1/receipts/{rc['id']}/confirm"))
        expected_audit.append(("procurement-service", "CONFIRM", "RECEIPT"))
        expect_error(g, "Xác nhận lần 2 → 409", 409, lambda: tk_hn.post(f"/api/v1/receipts/{rc['id']}/confirm"))
    expect_error(g, "Số lượng 0 → 400", 400, lambda: tk_hn.post("/api/v1/receipts", {
        "warehouseId": hn, "lines": [{"productId": product, "qty": 0, "unitPrice": 1}]}))
    expect_error(g, "Bán hàng tạo phiếu nhập → 403", 403, lambda: bh_hn.post("/api/v1/receipts", {
        "warehouseId": hn, "lines": [{"productId": product, "qty": 1, "unitPrice": 1}]}))
    expect_error(g, "Phiếu không tồn tại → 404", 404, lambda: tk_hn.get("/api/v1/receipts/99999999"))
    expect_error(g, "sort lạ → 400", 400, lambda: tk_hn.get("/api/v1/receipts", sort="x;drop,asc"))

    # ---------------- Q03 giữ hàng + hàng hỏng
    g = "Q03 Giữ hàng / hàng hỏng"
    holds = step(g, "Bán hàng HN giữ 2 SP cho khách", lambda: bh_hn.post("/api/v1/holds", {
        "warehouseId": hn, "productId": product, "qty": 2, "customerId": customer}))
    if holds:
        hid = holds[0]["id"]
        expected_audit.append(("inventory-service", "CREATE", "HOLD"))
        new_exp = (datetime.now() + timedelta(days=5)).replace(microsecond=0).isoformat()
        step(g, "Gia hạn giữ", lambda: bh_hn.patch(f"/api/v1/holds/{hid}/extend", {"expiresAt": new_exp}))
        expected_audit.append(("inventory-service", "EXTEND", "HOLD"))
        expect_error(g, "Thủ kho DN nhả hàng giữ kho HN → 403", 403, lambda: tk_dn.delete(f"/api/v1/holds/{hid}"))
        step(g, "Nhả hàng giữ", lambda: bh_hn.delete(f"/api/v1/holds/{hid}"))
        expected_audit.append(("inventory-service", "RELEASE", "HOLD"))
        expect_error(g, "Nhả lần 2 → 409", 409, lambda: bh_hn.delete(f"/api/v1/holds/{hid}"))
    expect_error(g, "Giữ vượt tồn → 409 STOCK_NOT_ENOUGH", 409, lambda: bh_hn.post("/api/v1/holds", {
        "warehouseId": hn, "productId": product, "qty": 999999}), "STOCK_NOT_ENOUGH")
    expect_error(g, "Thủ kho DN giữ hàng kho HN → 403", 403, lambda: tk_dn.post("/api/v1/holds", {
        "warehouseId": hn, "productId": product, "qty": 1}))
    expect_error(g, "Lượt giữ không tồn tại → 404", 404, lambda: bh_hn.delete("/api/v1/holds/99999999"))
    if step(g, "Thủ kho HN đánh dấu 1 SP hỏng", lambda: tk_hn.post("/api/v1/stocks/damaged", {
            "warehouseId": hn, "productId": product, "qty": 1})):
        expected_audit.append(("inventory-service", "MARK_DAMAGED", "DAMAGED"))

    # ---------------- Q04 chuyển kho
    g = "Q04 Chuyển kho"
    tr = step(g, "Thủ kho HN lập phiếu HN→DN 3 SP", lambda: tk_hn.post("/api/v1/transfers", {
        "fromWarehouseId": hn, "toWarehouseId": dn, "note": TAG,
        "items": [{"productId": product, "qtySent": 3}]}))
    if tr:
        tid = tr["id"]
        expected_audit.append(("inventory-service", "CREATE", "TRANSFER"))
        expect_error(g, "Cùng kho nguồn / đích → 400", 400, lambda: tk_hn.put(f"/api/v1/transfers/{tid}", {
            "fromWarehouseId": hn, "toWarehouseId": hn, "items": [{"productId": product, "qtySent": 3}]}))
        t = step(g, "Gửi duyệt (giữ hàng kho nguồn)", lambda: tk_hn.post(f"/api/v1/transfers/{tid}/submit"))
        expected_audit.append(("inventory-service", "SUBMIT", "TRANSFER"))
        if t and t["status"] == "PENDING":
            expect_error(g, "Thủ kho duyệt → 403", 403, lambda: tk_hn.post(f"/api/v1/transfers/{tid}/approve"))
            step(g, "Quản lý duyệt", lambda: ql.post(f"/api/v1/transfers/{tid}/approve"))
            expected_audit.append(("inventory-service", "APPROVE", "TRANSFER"))
        step(g, "Thủ kho HN xuất → IN_TRANSIT", lambda: tk_hn.post(f"/api/v1/transfers/{tid}/ship", {
            "shippingMethod": None, "trackingNo": "UAT-1"}))
        expected_audit.append(("inventory-service", "SHIP", "TRANSFER"))
        expect_error(g, "Hủy sau khi xuất → 409", 409, lambda: tk_hn.post(f"/api/v1/transfers/{tid}/cancel"))
        item_id = tr["items"][0]["id"]
        expect_error(g, "Thủ kho HN nhận thay kho DN → 403", 403, lambda: tk_hn.post(
            f"/api/v1/transfers/{tid}/receive", {"items": [{"itemId": item_id, "qtyReceived": 3}]}))
        recv = step(g, "Thủ kho DN nhận thiếu 1 → DISCREPANCY", lambda: tk_dn.post(
            f"/api/v1/transfers/{tid}/receive", {"items": [{"itemId": item_id, "qtyReceived": 2}]}))
        expected_audit.append(("inventory-service", "RECEIVE", "TRANSFER"))
        if recv and recv.get("discrepancies"):
            did = recv["discrepancies"][0]["id"]
            expect_error(g, "Cách xử lý sai enum → 400", 400, lambda: ql.post(
                f"/api/v1/transfers/{tid}/discrepancies/{did}/resolve", {"resolution": "BO_QUA"}))
            step(g, "Quản lý xử lý sai lệch: mất (LOSS)", lambda: ql.post(
                f"/api/v1/transfers/{tid}/discrepancies/{did}/resolve", {"resolution": "LOSS", "note": TAG}))
            expected_audit.append(("inventory-service", "RESOLVE_DISCREPANCY", "TRANSFER"))
            step(g, "Quản lý đóng phiếu", lambda: ql.post(f"/api/v1/transfers/{tid}/complete"))
            expected_audit.append(("inventory-service", "COMPLETE", "TRANSFER"))

    # ---------------- Q05 kiểm kê (khóa kho)
    g = "Q05 Kiểm kê"
    sk = step(g, "Thủ kho HN lập phiếu kiểm kê có khóa giao dịch", lambda: tk_hn.post("/api/v1/stocktakes", {
        "warehouseId": hn, "productIds": [product], "lockTransactions": True, "note": TAG}))
    if sk:
        sid = sk["id"]
        expected_audit.append(("inventory-service", "CREATE", "STOCKTAKE"))
        confirm_blocked(g, "kho đang kiểm kê", tk_hn, hn, supplier, product)
        expect_error(g, "Gửi duyệt khi chưa đếm → 400", 400, lambda: tk_hn.post(f"/api/v1/stocktakes/{sid}/submit"))
        system_qty = sk["items"][0].get("systemQty") or 0
        step(g, f"Nhập số đếm = {system_qty}", lambda: tk_hn.put(f"/api/v1/stocktakes/{sid}/items", {
            "items": [{"productId": product, "actualQty": system_qty}]}))
        expected_audit.append(("inventory-service", "COUNT", "STOCKTAKE"))
        step(g, "Gửi duyệt", lambda: tk_hn.post(f"/api/v1/stocktakes/{sid}/submit"))
        expected_audit.append(("inventory-service", "SUBMIT", "STOCKTAKE"))
        expect_error(g, "Thủ kho tự duyệt → 403", 403, lambda: tk_hn.post(f"/api/v1/stocktakes/{sid}/approve"))
        step(g, "Quản lý duyệt → mở khóa kho", lambda: ql.post(f"/api/v1/stocktakes/{sid}/approve"))
        expected_audit.append(("inventory-service", "APPROVE", "STOCKTAKE"))
    expect_error(g, "Thủ kho DN lập kiểm kê kho HN → 403", 403, lambda: tk_dn.post("/api/v1/stocktakes", {
        "warehouseId": hn, "productIds": [product]}))

    # ---------------- Q06 phiếu xuất
    g = "Q06 Phiếu xuất"
    ex = step(g, "Bán hàng HN lập phiếu xuất 2 SP", lambda: bh_hn.post("/api/v1/exports", {
        "warehouseId": hn, "customerId": customer, "note": TAG,
        "lines": [{"productId": product, "qty": 2, "unitPrice": 550000}]}))
    if ex:
        eid = ex["id"]
        expected_audit.append(("sales-service", "CREATE", "EXPORT_SLIP"))
        step(g, "Sửa phiếu (3 SP)", lambda: bh_hn.put(f"/api/v1/exports/{eid}", {
            "warehouseId": hn, "customerId": customer, "note": TAG,
            "lines": [{"productId": product, "qty": 3, "unitPrice": 550000}]}))
        expected_audit.append(("sales-service", "UPDATE", "EXPORT_SLIP"))
        expect_error(g, "Xuất khi chưa xác nhận → 409", 409, lambda: tk_hn.post(f"/api/v1/exports/{eid}/export"))
        step(g, "Thủ kho xác nhận", lambda: tk_hn.post(f"/api/v1/exports/{eid}/confirm"))
        expected_audit.append(("sales-service", "CONFIRM", "EXPORT_SLIP"))
        expect_error(g, "Thủ kho DN xuất phiếu kho HN → 403", 403, lambda: tk_dn.post(f"/api/v1/exports/{eid}/export"))
        ex = step(g, "Thủ kho xuất → trừ tồn", lambda: tk_hn.post(f"/api/v1/exports/{eid}/export"))
        expected_audit.append(("sales-service", "EXPORT", "EXPORT_SLIP"))
        expect_error(g, "Hủy phiếu đã xuất → 409", 409, lambda: tk_hn.post(f"/api/v1/exports/{eid}/cancel"))
    expect_error(g, "Xuất vượt quyền vai trò (bán hàng bấm xuất) → 403", 403,
                 lambda: bh_hn.post("/api/v1/exports/99999999/export"))
    expect_error(g, "Phiếu không tồn tại → 404", 404, lambda: tk_hn.get("/api/v1/exports/99999999"))

    # ---------------- Q07 đổi trả
    g = "Q07 Đổi trả"
    if ex and ex.get("status") == "EXPORTED":
        line_id = ex["lines"][0]["id"]
        expect_error(g, "Trả nhiều hơn số đã bán → 400", 400, lambda: bh_hn.post(
            "/api/v1/sales-returns", {"exportSlipId": ex["id"], "returnWarehouseId": hn,
                                      "items": [{"exportItemId": line_id, "qty": 99, "condition": "GOOD"}]}))
        sr = step(g, "Bán hàng lập phiếu trả 1 SP", lambda: bh_hn.post("/api/v1/sales-returns", {
            "exportSlipId": ex["id"], "returnWarehouseId": hn, "reason": TAG,
            "items": [{"exportItemId": line_id, "qty": 1, "condition": "GOOD"}]}))
        if sr:
            expected_audit.append(("sales-service", "CREATE", "SALES_RETURN"))
            expect_error(g, "Bán hàng hoàn tất → 403", 403,
                         lambda: bh_hn.post(f"/api/v1/sales-returns/{sr['id']}/complete"))
            step(g, "Thủ kho hoàn tất (nhập hàng trả)", lambda: tk_hn.post(
                f"/api/v1/sales-returns/{sr['id']}/complete"))
            expected_audit.append(("sales-service", "COMPLETE", "SALES_RETURN"))
            expect_error(g, "Hủy phiếu đã hoàn tất → 409", 409,
                         lambda: tk_hn.post(f"/api/v1/sales-returns/{sr['id']}/cancel"))

    # ---------------- Q08 cho thuê
    g = "Q08 Cho thuê"
    rt = step(g, "Bán hàng HN lập phiếu thuê 2 SP", lambda: bh_hn.post("/api/v1/rentals", {
        "rentalType": "RENT", "warehouseId": hn, "customerId": customer, "depositAmount": 500000,
        "dueDate": (date.today() + timedelta(days=7)).isoformat(), "note": TAG,
        "items": [{"productId": product, "qty": 2, "dailyRate": 15000}]}))
    if rt:
        rid = rt["id"]
        expected_audit.append(("rental-service", "CREATE", "RENTAL"))
        expect_error(g, "Hạn trả trước ngày bắt đầu → 400", 400, lambda: tk_hn.put(f"/api/v1/rentals/{rid}", {
            "dueDate": (date.today() - timedelta(days=30)).isoformat()}))
        step(g, "Gia hạn", lambda: tk_hn.put(f"/api/v1/rentals/{rid}", {
            "dueDate": (date.today() + timedelta(days=10)).isoformat()}))
        expected_audit.append(("rental-service", "UPDATE", "RENTAL"))
        item_id = rt["items"][0]["id"]
        expect_error(g, "Trả quá số đang thuê → 400", 400, lambda: tk_dn.post(f"/api/v1/rentals/{rid}/returns", {
            "returnWarehouseId": dn, "items": [{"rentalItemId": item_id, "qty": 5, "condition": "GOOD"}]}))
        step(g, "Khách trả 1 SP tại kho DN (kho khác)", lambda: tk_dn.post(f"/api/v1/rentals/{rid}/returns", {
            "returnWarehouseId": dn, "items": [{"rentalItemId": item_id, "qty": 1, "condition": "GOOD"}]}))
        expected_audit.append(("rental-service", "RETURN", "RENTAL"))
        expect_error(g, "Hủy phiếu đã trả một phần → 409", 409, lambda: tk_hn.post(f"/api/v1/rentals/{rid}/cancel"))
    expect_error(g, "Loại phiếu sai enum → 400", 400, lambda: bh_hn.post("/api/v1/rentals", {
        "rentalType": "THUE", "warehouseId": hn, "customerId": customer,
        "dueDate": date.today().isoformat(), "items": [{"productId": product, "qty": 1}]}))
    expect_error(g, "Thủ kho DN lập phiếu thuê kho HN → 403", 403, lambda: tk_dn.post("/api/v1/rentals", {
        "rentalType": "RENT", "warehouseId": hn, "customerId": customer,
        "dueDate": (date.today() + timedelta(days=3)).isoformat(), "items": [{"productId": product, "qty": 1}]}))

    # ---------------- Q09 nhật ký thao tác
    g = "Q09 Nhật ký thao tác"
    deadline = time.time() + 60  # outbox relay vài giây / lần, report-service ghi khi nhận event
    missing = expected_audit
    since = started - timedelta(seconds=5)
    while time.time() < deadline:
        logs = rows(admin.get("/api/v1/audit-logs", **{"from": date.today().isoformat(), "size": 500}))
        fresh = [l for l in logs if datetime.fromisoformat(l["createdAt"][:19]) >= since]
        have = {(l["service"], l["action"], l["entity"]) for l in fresh}
        missing = [e for e in dict.fromkeys(expected_audit) if e not in have]
        if not missing:
            break
        time.sleep(3)
    for e in dict.fromkeys(expected_audit):
        check(g, " ".join(e), e not in missing)
    if not missing:
        sample = next(l for l in fresh if l["service"] == "sales-service" and l["action"] == "EXPORT")
        check(g, "Dòng EXPORT ghi đúng người / kho", sample["username"] == "thukho.hn"
              and sample["warehouseId"] == hn, f"{sample['username']} / kho {sample['warehouseId']}")


def write_report(path):
    ok = sum(1 for r in results if r[2])
    lines = [f"# Kết quả UAT tự động – phần Quân ({datetime.now():%d/%m/%Y %H:%M})", "",
             f"Gateway `{GATEWAY}`, tenant `{TENANT}`. **{ok}/{len(results)} đạt.**", "",
             "| Nhóm | Mục | Kết quả | Ghi chú |", "|---|---|---|---|"]
    for gname, name, passed, note in results:
        lines.append(f"| {gname} | {name} | {'Đạt' if passed else '**Lỗi**'} | {note.replace('|', '/')} |")
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--report", help="ghi kết quả ra file Markdown")
    args = ap.parse_args()
    if not ADMIN_PASSWORD or not DEMO_PASSWORD:
        sys.exit("Thiếu ADMIN_PASSWORD / DEMO_PASSWORD")
    run()
    if args.report:
        write_report(args.report)
    failed = [r for r in results if not r[2]]
    print(f"\n{len(results) - len(failed)}/{len(results)} đạt")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
