# Báo cáo hiệu năng W9 – Quân (T51, SRS mục 8)

Nhánh `quan/w9` (tách từ `quan/w8`). Ngày đo: 07/12/2026.

**Yêu cầu SRS 8:** thời gian phản hồi p95 ≤ 500 ms; tra tồn 1 sản phẩm ở mọi kho ≤ 1 s.

**Kết luận:** đạt sau khi sửa. Tải thực tế (50 người, nghỉ ~1 s giữa 2 thao tác): p95 chung **87 ms**, tra tồn
1 SP mọi kho p95 **35 ms**. Tải dồn (20 luồng gửi liên tục, không nghỉ): p95 chung **383 ms**; trước khi sửa là
1.532 ms.

## 1. Cách đo

- **Máy:** Windows 10, 8 luồng CPU. MySQL 8.4 / Redis / RabbitMQ chạy bằng `docker compose`. inventory-service
  chạy jar, profile `dev`, `-Xmx1g`, Hikari mặc định (10 kết nối). Script đo chạy cùng máy, nên số đo gồm cả phần
  máy bị script chiếm.
- **Gọi thẳng cổng 8083** với header như gateway gắn (giống test W8). Chưa đo qua gateway, nên chưa tính thời gian
  kiểm JWT và chuyển tiếp ở gateway.
- **Dữ liệu:** tenant riêng `perf` (`TENANTS=tigernet,perf`), nạp bằng `Backend/perf/inventory-perf-seed.sql`.
  Quy mô lớn hơn nhiều so với TigerNet thật:

  | Bảng | Số dòng |
  |---|---|
  | Kho | 20 |
  | `stock_balances` (5.000 SP × 20 kho) | 100.000 |
  | `stock_items` (serial) | 200.000 |
  | `stock_movements` (1 năm) | 1.000.000 |
  | `stock_holds` | 20.000 |

- **Script:** `Backend/perf/load_test.py` (chỉ dùng thư viện chuẩn Python). Mỗi luồng là 1 người dùng, chọn API
  ngẫu nhiên theo tỉ lệ dưới đây. 10–15 s đầu chạy nóng JVM, không tính. Tỉ lệ: tra tồn 1 SP mọi kho 25%, tồn theo
  kho 15%, tra serial 10%, nhật ký theo kho 10%, các API còn lại 5% mỗi loại. Có 1 API ghi:
  `/internal/stock/receive`.

```powershell
cd Backend
$env:PYTHONIOENCODING = "utf-8"
python perf/load_test.py --internal-key <INTERNAL_API_KEY> --users 50 --think 1000 --seconds 60
```

## 2. Kết quả

### 2.1. Trước khi sửa – tải dồn 20 luồng, không nghỉ

29 req/s, p95 chung **1.532 ms**. Mọi API đọc trên bảng lớn đều vượt 500 ms:

| API | p50 | p95 | p99 |
|---|---:|---:|---:|
| Tồn 1 SP mọi kho `/stocks/products/{id}` | 507 | 1.177 | 1.446 |
| Nhật ký theo SP `/stocks/movements?productId` | 1.654 | 2.873 | 3.184 |
| Nhật ký theo kho `/stocks/movements?warehouseId` | 878 | 1.578 | 2.154 |
| Serial theo kho + tìm `/stocks/items?warehouseId&q` | 1.055 | 2.060 | 2.358 |
| Danh sách kho `/warehouses` | 989 | 2.003 | 2.263 |
| **Tất cả** | **618** | **1.532** | **2.290** |

Gọi tuần tự từng request thì tra tồn 1 SP chỉ ~13 ms. Chậm khi có tải là do vài truy vấn nặng chiếm hết kết nối DB,
các API nhẹ phải xếp hàng chờ.

### 2.2. Nguyên nhân (đo bằng `performance_schema` và `EXPLAIN ANALYZE`)

| # | Truy vấn | Vấn đề | Số dòng đọc / lần |
|---|---|---|---:|
| 1 | Nhật ký lọc theo sản phẩm (COUNT + SELECT) | Không có index `product_id` → quét cả bảng rồi sắp xếp | ~1.000.000 |
| 2 | COUNT nhật ký / tồn / serial (mọi bộ lọc) | Câu JPQL dạng `(:x IS NULL OR cột = :x)`: MySQL vẫn phải đọc dòng thật để xét cột của bộ lọc **không dùng**, nên bỏ covering index. COUNT nhật ký 1 kho: **105 ms**, viết điều kiện thẳng chỉ **13 ms** | 50.000 (đọc cả dòng) |
| 3 | Tổng tồn / giá trị tồn từng kho (danh sách kho) | Đọc từng dòng `stock_balances` để lấy `qty_on_hand`, `avg_cost` | 100.000 |
| 4 | Serial theo kho | `warehouse_id IN … OR last_warehouse_id IN …`: `last_warehouse_id` không có index → quét cả bảng | 200.000 |

### 2.3. Đã sửa

- **Migration `V7__perf_indexes.sql` (inventory):**
  - `stock_movements (product_id, created_at, id)` – sửa #1.
  - `stock_items (last_warehouse_id)` – MySQL gộp 2 index (index_merge union) – sửa #4.
  - `stock_balances (warehouse_id, qty_on_hand, avg_cost)` – tổng theo kho đọc hết từ index – sửa #3. MySQL tự bỏ
    index FK `warehouse_id` cũ vì index mới đã bắt đầu bằng `warehouse_id`.
- **Điều kiện động – sửa #2:** `StockMovementRepository.search`, `StockItemRepository.search`,
  `StockBalanceRepository.search` chuyển từ `@Query` sang `Specification`. Bộ lọc nào không có giá trị thì không
  có trong câu SQL. Chữ ký hàm giữ nguyên, service và test không đổi.

### 2.4. Sau khi sửa – tải dồn 20 luồng, không nghỉ

98 req/s (trước: 29). p95 chung **383 ms**. Lượt đo giữa chừng chỉ thêm index, chưa đổi điều kiện động: 68 req/s,
p95 584 ms – nhật ký theo kho vẫn p95 798 ms vì COUNT còn đọc cả dòng (#2).

| API | p50 | p95 | p99 |
|---|---:|---:|---:|
| Tồn 1 SP mọi kho | 156 | 299 | 379 |
| Tồn theo kho | 193 | 338 | 403 |
| Tồn theo SP (`/stocks?productId`) | 164 | 335 | 409 |
| Tra serial | 160 | 322 | 388 |
| Serial theo kho + tìm | 378 | **579** | 696 |
| SP dưới ngưỡng | 178 | 308 | 381 |
| Nhật ký theo kho | 196 | 339 | 438 |
| Nhật ký theo SP | 178 | 337 | 449 |
| Hàng giữ theo kho | 172 | 299 | 380 |
| Danh sách kho | 292 | 463 | 534 |
| `/internal/stock/check` | 157 | 313 | 389 |
| `/internal/stock/receive` (ghi) | 204 | 418 | 519 |
| **Tất cả** | **182** | **383** | **509** |

### 2.5. Sau khi sửa – tải thực tế 50 người, nghỉ 0,5–1,5 s

47 req/s, không lỗi. p95 chung **87 ms**.

| API | p50 | p95 | p99 |
|---|---:|---:|---:|
| Tồn 1 SP mọi kho | 16 | **35** | 56 |
| Tồn theo kho | 35 | 58 | 77 |
| Tra serial | 18 | 38 | 46 |
| Serial theo kho + tìm | 95 | 176 | 251 |
| Nhật ký theo kho | 35 | 63 | 90 |
| Nhật ký theo SP | 21 | 42 | 77 |
| Danh sách kho | 71 | 119 | 220 |
| `/internal/stock/receive` (ghi) | 40 | 64 | 109 |
| **Tất cả** | **27** | **87** | **140** |

## 3. Còn lại / chưa đo

- **Tìm serial theo một phần chuỗi** (`q`) vẫn phải quét các serial của kho (`LIKE '%…%'` không dùng được index).
  Chỉ vượt 500 ms ở tải dồn (p95 579 ms); tải thực tế 176 ms. Nếu cần: chỉ tìm theo đầu chuỗi, hoặc dùng full-text
  ngram.
- **Chưa đo qua gateway** và chưa đo procurement / sales / rental. Danh sách phiếu ở các service này cũng dùng dạng
  `(:x IS NULL OR …)`, nhưng bảng nhỏ hơn nhiều (vài nghìn phiếu / năm), nên chưa sửa.
- Holds / transfers / stocktakes (inventory) vẫn để `@Query` dạng cũ: bảng nhỏ, đo không thấy chậm.
- Báo cáo chung mục SRS 8 nên gộp bảng này với kết quả `uat_check.py` của Nhật (PR #22): bảng này cho inventory
  trên dữ liệu lớn, bảng của Nhật cho toàn bộ luồng qua gateway.

## Lưu ý khi triển khai

- **V7 trên DB đã có nhiều dữ liệu:** Flyway chạy `CREATE INDEX` lúc inventory khởi động, thời gian tỉ lệ với số dòng
  `stock_movements` / `stock_items` / `stock_balances`. Với dữ liệu TigerNet thật (nhỏ) thì không đáng kể. Với DB cỡ
  tenant `perf` (1 triệu dòng nhật ký), inventory khởi động chậm hơn trong lần nâng cấp đó. Ở mục Tái hiện, V7 chạy
  trên bảng rỗng (Flyway chạy trước khi nạp dữ liệu) nên không thấy.
- **Tenant `perf` chỉ để đo trên máy dev.** Không thêm `perf` vào `TENANTS` của VPS demo, không chạy
  `inventory-perf-seed.sql` trên DB demo / thật.

## 4. Tái hiện

```powershell
cd Backend
docker compose up -d mysql redis rabbitmq
.\mvnw.cmd -pl services/inventory-service -am package -DskipTests
# chép jar sang thư mục không dấu (java -jar không mở được đường dẫn có dấu)
$env:TENANTS = "tigernet,perf"; java -jar D:\mi_perf\inventory.jar --spring.profiles.active=dev --eureka.client.enabled=false
```

Đợi Flyway chạy xong cho `inventory_perf`, rồi nạp dữ liệu (~1,5 phút) và đo:

```powershell
Get-Content perf\inventory-perf-seed.sql -Raw | docker exec -i microinvent-mysql-1 mysql -uroot -proot inventory_perf
```

```powershell
python perf/load_test.py --internal-key dev-only-internal-key --users 20 --seconds 60 --warmup 15
```
