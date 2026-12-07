# Báo cáo test W8 – Quân (T43 kiểm kê, T44 kịch bản SRS 8.5 + vượt quyền kho)

Nhánh `quan/w8` (tách từ `quan/w7`). Ngày chạy: 06/12/2026. Máy: Windows 10, Docker Desktop (MySQL 8.4, Redis 7.4 qua Testcontainers).

## 1. Kết quả build

- `mvnw clean verify` toàn backend: **BUILD SUCCESS**, 0 lỗi, 0 skip (integration test chạy thật trên Docker).
- Test mới của tuần:
  - `StocktakeIntegrationTest` (inventory, T43): 9 test, xanh.
  - `Srs85ScenarioIntegrationTest` (inventory, T44): 10 test, xanh. Test gọi **qua HTTP** (MockMvc), header `X-User-*` gắn giống gateway, API nội bộ gọi kèm `X-Internal-Key` + `Idempotency-Key` giống Feign.
  - Unit test cũ (`InternalStockServiceTest`, `HoldServiceTest`, `StockReservationTest`) sửa lại stub vì kiểm kho chuyển sang `WarehouseRepository#shareLock`.

## 2. Kịch bản SRS 8.5 (phần inventory / procurement / sales / rental)

Bản SRS 8.5 đầy đủ nằm trên Drive, không có trong repo. Bảng dưới ghép số kịch bản theo cột "SRS" của sheet *API - Quân*.

| # | Nội dung (theo sheet API) | Test |
|---|---|---|
| 1 | Xác nhận phiếu nhập → cộng tồn kho nhận | `Srs85…s1_receiptAddsStockOnlyAtReceivingWarehouse` (chỉ kho nhận tăng; gọi lại cùng Idempotency-Key không cộng 2 lần) |
| 2 | Xuất kho → trừ tồn kho xuất | `Srs85…s2_exportDeductsOnlyExportingWarehouse` (kho khác không đổi; thiếu hàng → 409 `STOCK_NOT_ENOUGH`, `/check` gợi ý kho còn hàng) |
| 3 | Chuyển kho: xuất → IN_TRANSIT, trừ tồn kho nguồn | `Srs85…s3_s4_…`, `TransferIntegrationTest` |
| 4 | Chuyển kho: nhận thiếu → DISCREPANCY | `Srs85…s3_s4_…` (thủ kho nguồn không nhận thay → 403), `TransferIntegrationTest` (3 cách xử lý sai lệch) |
| 5 | 2 request cùng serial → chỉ 1 thành công | `Srs85…s5_…` (2 request HTTP song song → đúng 1 × 200, 1 × 409), `InventoryIntegrationTest` |
| 6 | **Chưa rõ** – sheet API không gắn #6 cho endpoint nào | Cần đối chiếu SRS gốc |
| 7 | Trả hàng thuê tại kho khác | `Srs85…s7_…`, `ReturnInIntegrationTest`, `RentalIntegrationTest` |
| 8 | Đổi trạng thái kho (tạm ngưng) | `Srs85…s8_…` (chỉ ADMIN; kho SUSPENDED → nhập / giữ hàng 409; hoạt động lại thì nhập được) |
| 9 | Hủy phiếu chuyển (chỉ trước khi xuất) | `Srs85…s9_…`, `TransferIntegrationTest` |
| 10 | Báo cáo doanh thu theo kho | Phần report-service của Nhật (API #64) – không nằm trong test này |

Thêm: `Srs85…stocktakeLockBlocksTransactionsUntilApproved` – kho đang kiểm kê có khóa thì nhập / gửi duyệt chuyển kho → 409; duyệt xong mở lại.

## 3. Gọi API trực tiếp vượt quyền kho

`Srs85…directApiCallsOnUnassignedWarehouseAreRejected`: thủ kho được gán kho A gọi thẳng API trên kho B (không qua giao diện). Mọi lời gọi đều trả **403 `WAREHOUSE_FORBIDDEN`**, và tồn, hàng giữ, trạng thái phiếu của kho B không đổi:

- Tồn: `GET /stocks?warehouseId`, `GET /stocks/movements`, `POST /stocks/damaged`.
- Giữ hàng: `POST /holds`, `GET /holds?warehouseId`.
- Chuyển kho: tạo phiếu từ kho B, xem / gửi duyệt / hủy phiếu B→C.
- Kiểm kê: lập phiếu, xem danh sách theo kho, xem, nhập số đếm, hủy. MANAGER chỉ được gán kho A duyệt phiếu kho B cũng bị chặn.
- `GET /stocktakes` không lọc: danh sách không có phiếu của kho B.

`Srs85…missingUserWrongRoleAndMissingInternalKeyAreRejected`:

- Không có header user → 401. SALES lập phiếu kiểm kê → 403 `FORBIDDEN`. ACCOUNTANT xem kiểm kê → 403.
- `/internal/stock/receive` thiếu hoặc sai `X-Internal-Key` → bị chặn, không cộng tồn.
- Tham số sai (`status=XYZ`, `sort` lạ, thiếu kho) → 400. Phiếu không tồn tại → 404.

## 4. T43 – kiểm kê

### Test tự động (`StocktakeIntegrationTest`)

- **Có khóa:** lập phiếu chụp tồn và khóa kho (nhập / giữ → 409). Đếm hàng thường thiếu 2, serial thiếu 1 → duyệt:
  - Tồn giảm đúng; serial thiếu → `LOST`.
  - Nhật ký `ADJUST` / `STOCKTAKE` đúng `qty_before` / `qty_after` / giá vốn.
  - Mở khóa kho. Duyệt / hủy lại → 409.
- **Tìm lại serial `LOST`:** quét thấy ở lần kiểm sau → về kho `AVAILABLE`, cộng tồn, giá vốn giữ đúng.
- **Không khóa** (sửa theo review #26 🟠1). Quy tắc: lúc nhập số đếm, mỗi dòng ghi lại `systemQty` = tồn thực lúc đó, hàng serial ghi thêm các serial đang ở kho lúc đó. Lúc duyệt cộng / trừ `actualQty − systemQty` vào tồn hiện tại, nên giao dịch trước lúc đếm đã nằm trong số đếm và giao dịch sau lúc đếm đã nằm trong tồn hiện tại, không bị tính 2 lần.
  - Tồn 10, lập phiếu, nhập 5, đếm 14 → thiếu 1; nhập thêm 2 trước khi duyệt → tồn sau duyệt 16.
  - Tồn 10, lập phiếu, xuất bán 3, đếm kệ 7 → không điều chỉnh, tồn 7 (ví dụ trong review).
  - Hàng serial: quét 1, 2 (thiếu 3); sau lúc quét nhập số 4 và bán số 1 → chỉ số 3 bị LOST, số 4 vẫn ở kho, số 1 vẫn SOLD.
- **Sản phẩm chưa có tồn** (chỉ định trong phiếu) đếm ra hàng → cộng tồn.
- **Hủy:** mở khóa, không đổi tồn, lập được phiếu mới.
- **Nhật ký, event, màn kho** (review #26 🟢): mỗi serial mất / tìm lại ghi 1 dòng `ADJUST` có `stock_item_id`. Duyệt ghi outbox `stocktake.completed` (số dòng lệch, tổng giá trị lệch) và `audit.log` (APPROVE / STOCKTAKE). `GET /warehouses/{id}` có `openStocktakeCode` khi kho có phiếu đang mở.
- **Lưu entity kho trong lúc khóa** (đổi tên / trạng thái) không xóa cờ khóa. Cột `is_stocktake_locked` để `updatable = false`.
- **Lỗi client:**
  - 400: sản phẩm không tồn tại, dòng không thuộc phiếu, thiếu số đếm, serial cho hàng không serial, số đếm ≠ số serial, serial lạ / lặp / ở kho khác, gửi duyệt khi chưa đếm hết.
  - 409: kho rỗng, phiếu thứ 2 cùng kho, sai trạng thái.
  - 404: kho / phiếu không tồn tại.
  - 403: không có quyền kho.
- **Không trừ quá hàng đang giữ:** duyệt mà tồn sau điều chỉnh < giữ + hỏng → 409. Serial đang giữ cho phiếu xuất mà không quét thấy → 409.
- **Đồng thời:** lập phiếu khóa kho chạy cùng 6 lần nhập hàng. Lần nhập nào thành công đều nằm trong số chụp, lần đến sau nhận 409; không có deadlock hay lỗi 500.

### Chạy thật

Profile `dev`, MySQL / Redis / RabbitMQ bằng docker compose, catalog + inventory jar. Gọi thẳng :8083 với header như gateway.

- Flyway lên V6 trên `inventory_tigernet` (sau review thêm V6_1).
- **Lỗi trả đúng mã:**
  - 403: thủ kho kho khác; MANAGER nhập số đếm; thủ kho duyệt.
  - 401: không header.
  - 400: thiếu kho, `sort` lạ, `status` lạ, serial ở kho khác, serial cho hàng không serial, sản phẩm không trong phiếu, số âm, gửi duyệt khi chưa đếm.
  - 404: kho / phiếu không tồn tại.
  - 409: phiếu thứ 2 cùng kho; nhập kho đang khóa; duyệt khi chưa gửi; duyệt lại; hủy phiếu đã duyệt.
- **Luồng PKK-2026-0001** (kho HN01, có khóa): đếm `CAP-29261` 6/7, quét 1/2 serial `RT-SER-29261` → duyệt:
  - Tồn 9 → 6 và 2 → 1; `PR-29261-2` → `LOST`.
  - 2 dòng nhật ký `ADJUST`; cờ khóa kho về 0.
- **Hủy phiếu** → cờ khóa về 0.
- **Phiếu thứ 3** quét lại `PR-29261-2` → serial về kho, tồn trở lại như trước khi thử.

## 5. Thay đổi ngoài kiểm kê cần reviewer chú ý

Mọi thao tác đổi tồn thực (`InternalStockService`, `HoldService`, `TransferService` → `requireWritable`) giờ đọc kho bằng `SELECT … FOR SHARE` (khóa S dòng kho) thay vì `findById`. Lý do:

- Không khóa thì một request đã qua bước kiểm cờ (cờ còn false) vẫn ghi tồn **sau** khi phiếu kiểm kê đã chụp tồn và bật khóa.
- Giờ phiếu kiểm kê khóa X dòng kho. Phiếu phải chờ các thao tác đang chạy commit xong, và thao tác đến sau thấy cờ khóa.

`commit` đổi thứ tự: kiểm kho trước rồi mới khóa dòng tồn. Mọi luồng cùng thứ tự kho → dòng tồn → serial, tránh deadlock với phiếu kiểm kê.

## 6. Chưa làm / cần nhóm chốt

- **Phiếu khóa kho bị bỏ quên:** mới hiện mã phiếu trên màn kho (`openStocktakeCode`), chưa có cảnh báo định kỳ. Thêm loại cảnh báo mới cần sửa ENUM `notifications.type` của notification-service (Nhật).

- **Kịch bản 8.5#6:** chưa biết nội dung, cần SRS gốc.
- **Kịch bản 8.5#10:** thuộc report-service (Nhật).
- **Test xuyên service** (procurement → inventory thật, có RabbitMQ): chưa có. Mỗi service hiện test với service kia giả lập; T44 test inventory qua HTTP thật.
- **Vị trí Khu-Kệ-Ô (#79–81, stretch P2):** chưa làm.
- **Phiếu đổi trả `DRAFT` hết hạn** (để lại từ review PR #25): chờ nhóm chốt cách làm.
