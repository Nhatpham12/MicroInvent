# Báo cáo – Kiến trúc hệ thống và Cơ sở dữ liệu (phần Quân, T54)

> Viết theo code nhánh `quan/w9` (07/12/2026). `Docs/Thiet_ke_he_thong.md` là bản thiết kế ban đầu (5 service,
> có order-service); khung `Backend/` hiện tại đã tách thành 10 service, chương này mô tả đúng bản đang chạy.
> Phạm vi chi tiết: inventory, procurement, sales (phiếu xuất, đổi trả), rental. Các service còn lại (identity,
> catalog, notification, report, file, tenant) chỉ nêu vai trò – phần chi tiết do Nhật viết.

## 1. Kiến trúc tổng quan

### 1.1. Các thành phần

| Thành phần | Cổng | Database (mỗi tenant 1 DB) | Trách nhiệm |
|---|---|---|---|
| discovery-server | 8761 | – | Eureka: đăng ký và tìm service |
| api-gateway | 8080 | – | Điểm vào duy nhất `/api/v1/**`: xác thực JWT, xóa header nội bộ client tự gửi, gắn `X-Tenant-Id` / `X-User-*` từ token, route `lb://<service>` |
| tenant-service | 8090 | – | Danh sách tenant |
| identity-service | 8081 | `identity_<tenant>` | Đăng nhập, người dùng, vai trò, gán kho, cấu hình hệ thống |
| catalog-service | 8082 | `catalog_<tenant>` | Sản phẩm, nhóm, nhà cung cấp, khách hàng |
| **inventory-service** | 8083 | `inventory_<tenant>` | Kho, tồn theo (SP, kho) và theo serial, giữ hàng, chuyển kho, kiểm kê, nhật ký biến động. **Nguồn sự thật duy nhất về tồn** |
| **procurement-service** | 8084 | `procurement_<tenant>` | Phiếu nhập kho |
| **sales-service** | 8085 | `sales_<tenant>` | Phiếu xuất, tách phiếu theo kho, đổi / trả hàng (+ thanh toán, công nợ, bảo hành – Nhật) |
| **rental-service** | 8086 | `rental_<tenant>` | Cho thuê / cho mượn, trả hàng tại kho bất kỳ, phạt, trừ cọc |
| report-service | 8087 | `report_<tenant>` | Read model báo cáo, dashboard, xuất Excel/PDF, audit, backup |
| notification-service | 8088 | `notification_<tenant>` | Cảnh báo, thông báo realtime, email |
| file-service | 8089 | `file_<tenant>` | Lưu file (ảnh, biên bản) |
| Hạ tầng | 3306 / 6379 / 5672 | – | MySQL 8.4, Redis 7, RabbitMQ 3.13 (docker compose) |

**Đậm** = service Quân phụ trách.

```mermaid
flowchart LR
  FE[React Vite] -->|JWT| GW[api-gateway :8080]
  GW --> ID[identity] & CAT[catalog] & INV[inventory] & PRO[procurement] & SAL[sales] & REN[rental] & REP[report] & NOTI[notification]
  PRO -- Feign /internal/stock/* --> INV
  SAL -- Feign /internal/stock/* --> INV
  REN -- Feign /internal/stock/* --> INV
  PRO & SAL & REN -- Feign /internal/products,partners --> CAT
  INV & PRO & SAL & REN -- outbox → RabbitMQ inventory.events --> REP & NOTI
  INV & PRO & SAL & REN --- MY[(MySQL: &lt;service&gt;_&lt;tenant&gt;)]
  INV & PRO & SAL & REN --- RD[(Redis: Idempotency-Key)]
```

### 1.2. Đa tenant

- Mỗi service có 1 database riêng **cho từng tenant**: `inventory_tigernet`, `sales_tigernet`… (tenant-starter
  trong `libs/`). Khi service khởi động, tenant-starter tạo DataSource (Hikari) cho mỗi tenant trong `TENANTS`
  và chạy Flyway `db/migration` trên từng database.
- Tenant của request lấy từ JWT ở gateway, chuyển xuống bằng `X-Tenant-Id`; `TenantRoutingDataSource` chọn DB theo
  `TenantContext` (ThreadLocal).
- Code chạy ngoài HTTP request phải tự đặt tenant: job `@Scheduled` (nhả giữ hàng hết hạn, gửi outbox) lặp qua
  từng tenant; Feign interceptor chuyển tiếp `X-Tenant-Id`; event RabbitMQ mang `tenantId`.

### 1.3. Giao tiếp giữa các service

**Đồng bộ (Feign, API nội bộ `/internal/**`).** Chỉ inventory-service được đổi tồn. procurement / sales / rental
gọi:

| API | Dùng khi |
|---|---|
| `POST /internal/stock/check` | Kiểm tồn khả dụng, gợi ý kho khác còn hàng |
| `POST /internal/stock/receive` / `reverse` | Xác nhận / hủy phiếu nhập |
| `POST /internal/stock/reserve` / `commit` / `release` | Phiếu xuất, phiếu thuê: giữ hàng → xuất → nhả |
| `POST /internal/stock/return-in` | Nhận lại hàng thuê / hàng khách trả tại kho bất kỳ |

Mỗi lời gọi có `X-Internal-Key` (filter `InternalApiKeyFilter` chặn nếu sai) và `Idempotency-Key`. Khóa
idempotency cố định theo chứng từ, vd `RENTAL:<id>:<thời điểm tạo phiếu>:commit`: gọi lại sau timeout trả kết
quả cũ chứ không trừ tồn 2 lần (`IdempotencyService`, lưu Redis 24 giờ). Có thời điểm tạo phiếu trong khóa để
tạo lại DB (id bắt đầu lại từ 1) không đụng khóa cũ còn trong Redis.

**Bất đồng bộ (transactional outbox).** Service ghi event vào bảng `outbox_events` **trong cùng transaction**
với chứng từ; `OutboxRelay` (tenant-starter) đẩy lên exchange `inventory.events` của RabbitMQ, có `event_id`
(UNIQUE) để bên nhận bỏ tin trùng. Không mất event khi RabbitMQ tạm dừng, không có event "ma" khi transaction
rollback.

| Service | Event |
|---|---|
| procurement | `receipt.confirmed`, `receipt.updated`, `receipt.cancelled` |
| sales | `export.exported`, `return.completed` |
| rental | `rental.created`, `rental.returned` |
| inventory | `transfer.submitted`, `transfer.shipped`, `transfer.received`, `transfer.discrepancy` |

report-service dựng read model (`fact_sales`…) từ các event này; notification-service sinh cảnh báo.

**Bù trừ khi lỗi giữa chừng.** Không dùng transaction phân tán. Ví dụ lập phiếu thuê: rental gọi `reserve` →
`commit`, nếu transaction của rental rollback sau đó thì `afterCompletion(ROLLED_BACK)` gọi `release` (chưa
trừ tồn) hoặc `return-in` (đã trừ) với khóa riêng `:compensate`. Đổi / trả hàng có trạng thái `COMPLETING` cho
trường hợp kho đã đổi tồn mà sales chưa ghi xong: chỉ cho bấm Hoàn tất lại (cùng khóa), không cho hủy.

### 1.4. Phân quyền

- Gateway xác thực JWT rồi gắn `X-User-Id`, `X-User-Roles`, `X-Warehouse-Ids`, `X-All-Warehouses`. Header này
  client tự gửi bị gateway xóa.
- Trong service: `@RequireRoles` theo vai trò; quyền theo kho kiểm ở server (`UserContext.canAccessWarehouse`) cho
  mọi thao tác có kho – gọi thẳng API kho không được gán trả `403 WAREHOUSE_FORBIDDEN` (test
  `Srs85ScenarioIntegrationTest.directApiCallsOnUnassignedWarehouseAreRejected`, W8).

## 2. Cơ sở dữ liệu

### 2.1. Quy ước chung

- **Database per service per tenant**, migration bằng Flyway (`V<n>__*.sql`), Hibernate `ddl-auto=validate`.
  Dữ liệu demo chỉ nằm trong `db/dev-seed` (profile `dev`), không nằm trong `db/migration`.
- **FK chỉ trong 1 service.** Tham chiếu sang service khác lưu ID (`product_id`, `customer_id`,
  `warehouse_id`…) kèm **snapshot JSON** (`product_snapshot`, `partner_snapshot`, `customer_snapshot`) chụp lúc lập
  chứng từ – phiếu in lại không đổi khi danh mục đổi tên / giá.
- Mã chứng từ sinh từ bảng `doc_sequences (prefix, year, last_no)`: `INSERT … ON DUPLICATE KEY UPDATE last_no =
  last_no + 1` rồi đọc lại trong cùng transaction (dòng đã bị khóa X nên 2 phiếu không lấy trùng số):
  `PNK-2026-0001` (nhập), `PXK-` (xuất), `PCK-` (chuyển kho), `PKK-` (kiểm kê), `PCT-` / `PCM-` (thuê / mượn),
  `PTH-` (lượt trả hàng thuê), `PDT-` (đổi trả).
- Tiền `DECIMAL(18,2)`; trạng thái / loại dùng `ENUM` (Java enum `@Enumerated(STRING)`).
- Mỗi service có `outbox_events` (mục 1.3).

### 2.2. inventory-service

| Bảng | Nội dung |
|---|---|
| `warehouses` | Kho: mã, loại (MAIN / BRANCH / WARRANTY / DAMAGED), trạng thái, kho mặc định, cờ `is_stocktake_locked` |
| `stock_balances` | Tồn theo (SP, kho): `qty_on_hand` (gồm giữ + hỏng), `qty_hold`, `qty_damaged`, `qty_in_transit_in`, `qty_rented_loaned`, `avg_cost` (bình quân), `version`. UNIQUE (product_id, warehouse_id); `CHECK` không âm |
| `stock_items` | Từng đơn vị có serial (UNIQUE): kho hiện tại / kho gần nhất, trạng thái (AVAILABLE, HOLD, IN_TRANSIT, RENTED, LOANED, SOLD, DAMAGED…), giá vốn, chứng từ đang giữ |
| `stock_movements` | Nhật ký mọi biến động: loại, chứng từ (`ref_type`, `ref_id`), `qty_change`, `qty_before`, `qty_after`, giá vốn, người làm |
| `stock_holds` | Hàng giữ: SL hoặc serial, cho khách nào, theo chứng từ nào, hạn giữ, trạng thái |
| `product_warehouse_settings` | Ngưỡng tồn tối thiểu riêng theo (SP, kho) |
| `stock_transfers`, `stock_transfer_items`, `transfer_discrepancies` | Chuyển kho 8 trạng thái, dòng hàng + serial, biên bản sai lệch và cách xử lý |
| `stocktakes`, `stocktake_items` | Kiểm kê: số hệ thống (chụp lúc lập phiếu, ghi lại theo tồn lúc đếm), serial ở kho lúc đếm, số đếm, serial quét / thiếu / tìm lại, số đã điều chỉnh |
| `doc_sequences`, `outbox_events`, `shedlock` | Mã phiếu, outbox, khóa job chạy 1 instance |
| `warehouse_locations` | Khu-Kệ-Ô (stretch, chưa dùng) |

```mermaid
erDiagram
  warehouses ||--o{ stock_balances : "tồn theo SP"
  warehouses ||--o{ stock_items : "serial đang ở"
  warehouses ||--o{ stock_movements : "biến động"
  warehouses ||--o{ stock_holds : "giữ hàng"
  warehouses ||--o{ product_warehouse_settings : "ngưỡng"
  warehouses ||--o{ stocktakes : "kiểm kê"
  stock_items |o--o{ stock_holds : "giữ đúng serial"
  stock_items |o--o{ stock_movements : "serial"
  stock_transfers ||--|{ stock_transfer_items : "dòng"
  stock_transfers ||--o{ transfer_discrepancies : "sai lệch"
  stock_transfer_items ||--o{ transfer_discrepancies : ""
  stocktakes ||--|{ stocktake_items : "dòng"
  stock_balances {
    bigint id PK
    int product_id "ref catalog"
    int warehouse_id FK
    int qty_on_hand
    int qty_hold
    int qty_damaged
    int qty_in_transit_in
    int qty_rented_loaned
    decimal avg_cost
    int version
  }
  stock_items {
    bigint id PK
    varchar serial UK
    int product_id
    int warehouse_id FK
    int last_warehouse_id
    enum status
    decimal cost_price
  }
  stock_movements {
    bigint id PK
    int product_id
    int warehouse_id FK
    enum movement_type
    enum ref_type
    int ref_id
    int qty_change
    int qty_before
    int qty_after
  }
```

### 2.3. procurement-service, sales-service, rental-service

```mermaid
erDiagram
  goods_receipts ||--|{ goods_receipt_items : "dòng (serial JSON)"
  export_slips ||--|{ export_slip_items : "dòng (serial, bảo hành)"
  export_slips |o--o{ export_slips : "split_from_id (tách theo kho)"
  export_slips ||--o{ sales_returns : "phiếu bán gốc"
  export_slips |o--o| sales_returns : "new_export_slip_id (hàng đổi)"
  sales_returns ||--|{ sales_return_items : "dòng"
  export_slip_items ||--o{ sales_return_items : "trả từ dòng"
  rental_contracts ||--|{ rental_items : "dòng"
  rental_contracts ||--o{ rental_returns : "lượt trả"
  rental_returns ||--|{ rental_return_items : "dòng"
  rental_items ||--o{ rental_return_items : "trả từ dòng"
  goods_receipts {
    int id PK
    varchar code UK "PNK-"
    int warehouse_id "ref inventory"
    int supplier_id "ref catalog"
    json partner_snapshot
    enum status "DRAFT CONFIRMED CANCELLED"
    decimal total_amount
    decimal paid_amount
  }
  export_slips {
    int id PK
    varchar code UK "PXK-"
    int warehouse_id
    int customer_id
    enum status "PENDING CONFIRMED EXPORTED CANCELLED"
    boolean stock_reserved
    decimal total_amount
    decimal paid_amount
    decimal returned_credit
  }
  sales_returns {
    int id PK
    varchar code UK "PDT-"
    int return_warehouse_id
    enum return_type
    decimal fee_amount
    decimal refund_amount
    enum status "DRAFT COMPLETING COMPLETED CANCELLED"
  }
  rental_contracts {
    int id PK
    varchar code UK "PCT- PCM-"
    enum rental_type "RENT LOAN"
    int warehouse_id
    date due_date
    decimal deposit_amount
    decimal penalty_amount
    enum status
  }
  rental_returns {
    int id PK
    int return_warehouse_id "có thể khác kho xuất"
    date return_date
    int overdue_days
    decimal penalty_amount
    decimal deposit_deducted
  }
```

Ghi chú nghiệp vụ gắn với dữ liệu:

- **Công nợ sau đổi / trả**: còn nợ = `total_amount − paid_amount − returned_credit`. Hoàn tất đổi trả trừ phần
  khách được vào nợ phiếu gốc, rồi phiếu hàng đổi, dư mới hoàn tiền thật (`refund_amount`). Tiền hoàn thật ghi vào
  `payments` theo phiếu đổi trả (`ref_type = SALES_RETURN`, chỉ OUT, tổng ≤ `refund_amount`, khóa dòng
  `sales_returns`), không đụng `paid_amount` của phiếu gốc, nên công nợ không "hiện lại". Phiếu bán đã có đổi trả
  hoàn tất (hoặc có `returned_credit > 0`) chỉ hoàn tiền mặt / chuyển khoản ở chính phiếu đó tới phần khách trả dư
  (`paid_amount + returned_credit − total_amount`); phần còn lại báo lỗi và chỉ sang `SALES_RETURN`.
- **Thuê / mượn**: tiền thuê tính theo ngày thực. Mỗi lượt trả chốt SL × giá/ngày × số ngày từ ngày bắt đầu tới ngày
  trả (không quá hạn trả, tối thiểu 1 ngày) vào `rental_return_items.rent_amount`. `total_rent` = Σ tiền đã chốt;
  phần chưa trả tính lúc đọc, tới min(hôm nay, hạn trả). Phạt khi quá hạn ≥ 10 ngày (`RENT_PENALTY_GRACE_DAYS`) = số
  ngày quá hạn × giá thuê, trừ vào cọc còn lại; trả từng phần, mỗi lượt 1 `rental_returns`.
- **Phiếu xuất tách theo kho**: phiếu con trỏ `split_from_id` về phiếu gốc.

### 2.4. Nhất quán tồn kho và đồng thời

Kịch bản chấm điểm SRS 8.5#5 (2 request cùng serial → chỉ 1 thành công):

1. Mọi thay đổi tồn chỉ đi qua inventory-service, trong 1 `@Transactional`.
2. Dòng tồn đọc bằng `SELECT … FOR UPDATE` (`@Lock(PESSIMISTIC_WRITE)`), serial khóa theo thứ tự serial tăng dần
   (tránh deadlock); `stock_balances`, `stock_items` có `@Version`. Dòng tồn chưa có thì
   `INSERT … ON DUPLICATE KEY UPDATE` rồi mới khóa (không dùng `INSERT IGNORE` – gây deadlock S→X).
3. `CHECK (qty_on_hand >= 0 …)` ở DB là lớp chặn cuối.
4. Thứ tự khóa cố định **kho → dòng tồn → serial**. Thao tác đổi tồn khóa S dòng kho (`FOR SHARE`); lập phiếu kiểm
   kê khóa X dòng kho và bật `is_stocktake_locked` – phiếu kiểm kê chờ các thao tác đang chạy xong, thao tác đến
   sau thấy cờ và trả 409.
5. Thao tác "chỉ được có 1" (kho mặc định, mỗi kho 1 phiếu kiểm kê mở) khóa trước khi kiểm.

Kiểm chứng: `InventoryIntegrationTest`, `StocktakeIntegrationTest`, `Srs85ScenarioIntegrationTest` (Testcontainers
MySQL + Redis, chạy song song thật).

### 2.5. Index và hiệu năng

Index chính của inventory (ngoài PK / UNIQUE):

| Index | Phục vụ |
|---|---|
| `stock_balances (warehouse_id, qty_on_hand, avg_cost)` (V7) | Tổng tồn / giá trị tồn mỗi kho ở danh sách kho – đọc hết từ index |
| `stock_items (product_id, warehouse_id, status)`, `(last_warehouse_id)` (V7) | Serial theo SP / kho; danh sách serial theo kho (`warehouse_id OR last_warehouse_id`) |
| `stock_movements (warehouse_id, created_at)`, `(product_id, created_at, id)` (V7), `(created_at, id)`, `(ref_type, ref_id)` | Nhật ký theo kho / theo SP, feed cho report, lịch sử 1 chứng từ |
| `stock_holds (status, expires_at)`, `(ref_type, ref_id)` | Job nhả giữ hàng hết hạn; reserve / commit theo chứng từ |
| `stock_transfers (from_warehouse_id, status)`, `(to_warehouse_id, status)`, `(status, expected_date)` | Danh sách phiếu chuyển theo kho, cảnh báo quá hạn |

Kết quả đo theo SRS mục 8 (p95 ≤ 500 ms; tra tồn 1 SP mọi kho ≤ 1 s) và các sửa đổi ở W9: xem
`Docs/Bao_cao_hieu_nang_W9_Quan.md`.

### 2.6. Còn tồn tại

- Bảng `processed_requests` (inventory V1) không còn dùng – idempotency chuyển sang Redis (`IdempotencyService`).
  Giữ lại để không phải viết migration xóa bảng; có thể bỏ ở bản sau.
- `warehouse_locations` (Khu-Kệ-Ô) chưa có API.
- Ngưỡng tồn chung `products.min_stock` ở catalog chưa gộp vào `/stocks/low` (cần gọi catalog).
- Phiếu kiểm kê bỏ quên giữ kho bị khóa: `/warehouses` có `openStocktakeCode` nhưng chưa có cảnh báo tự động.
- Hàng thừa khi kiểm kê ở kho chưa có giá vốn lấy giá vốn kho khác, rồi giá nhập catalog. Phiếu lập trước bản sửa
  này không có giá nhập trong snapshot, nên nếu không kho nào có giá vốn thì giá trị lệch vẫn ghi 0.
- Lịch sử thanh toán (`GET /payments`): người không xem mọi kho chỉ lọc được theo phiếu bán (`EXPORT_SLIP`), chưa
  xem được các lần hoàn tiền theo phiếu đổi trả của kho mình.
- Phiếu đổi trả kẹt `COMPLETING`, phiếu thuê không rõ inventory đã trừ tồn: xử lý tay theo `Backend/README.md`.
