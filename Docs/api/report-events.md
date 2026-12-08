# Báo cáo (report-service) – event nguồn và API (W7, Nhật)

## 1. Event report-service nhận để tính doanh thu

Exchange `inventory.events`, queue `report.read-model` (DLQ `report.read-model.dlq`). Payload nằm trong
`DomainEvent.payload`. Ngày dạng `yyyy-MM-dd` hoặc `yyyy-MM-ddTHH:mm:ss` (giờ Việt Nam). Số tiền là số hoặc chuỗi số.
Event lặp (cùng `eventId`) bị bỏ qua; mỗi dòng phiếu chỉ nạp một lần.

Ràng buộc số (sai thì event vào DLQ, không ghi số sai vào read model): `qty` > 0; `unitPrice`, `unitCost`,
`rentAmount`, `penaltyAmount`, `feeAmount` ≥ 0. Dấu âm của hàng trả do report-service tự đặt (REFUND), người gửi luôn
gửi số dương.

| Event | Service gửi | Ghi vào fact_sales |
|---|---|---|
| `export.exported` (W6) | sales | `SALE`: SL × đơn giá (doanh thu), SL × giá vốn |
| `rental.returned` (W7) | rental (T41, Quân) | `RENT`: tiền thuê của lượt trả + phạt quá hạn |
| `return.completed` (W7) | sales (T42, Quân) | `REFUND` (âm) cho hàng trả + `RETURN_FEE` cho phí đổi trả |

### `rental.returned`: gửi mỗi lần khách trả hàng (trả một phần cũng gửi)

```json
{
  "returnId": 21,              // rental_returns.id (bắt buộc)
  "contractId": 8,
  "rentalType": "RENT",        // RENT | LOAN – LOAN không có doanh thu
  "warehouseId": 1,            // KHO XUẤT của hợp đồng (bắt buộc) – doanh thu tính cho kho này
  "returnWarehouseId": 2,      // kho nhận trả (có thể khác kho xuất)
  "returnDate": "2026-12-05",  // bắt buộc
  "customerId": 7,
  "salesUserId": 4,            // người lập hợp đồng (báo cáo doanh thu theo nhân viên)
  "penaltyAmount": 60000,      // phạt quá hạn của lượt trả này (0 nếu không)
  "lines": [ { "productId": 5, "qty": 2, "rentAmount": 200000 } ]   // rentAmount = tiền thuê của SL trả lượt này
}
```

### `return.completed`: gửi khi phiếu đổi / trả chuyển sang COMPLETED

```json
{
  "returnId": 31,              // sales_returns.id (bắt buộc)
  "exportSlipId": 12,          // phiếu bán gốc
  "returnType": "RETURN",      // RETURN | EXCHANGE_HIGHER_EQUAL | EXCHANGE_LOWER
  "warehouseId": 3,            // KHO CỦA PHIẾU BÁN GỐC – doanh thu trừ ở kho bán (thiếu thì dùng returnWarehouseId)
  "returnWarehouseId": 2,
  "returnDate": "2026-12-06",  // bắt buộc
  "customerId": 7,
  "salesUserId": 4,
  "feeAmount": 30000,          // phí theo bảng 3.8
  "refundAmount": 120000,      // chỉ để đối chiếu
  "lines": [ { "productId": 5, "qty": 1, "unitPrice": 150000, "unitCost": 100000 } ]  // giá của phiếu bán gốc
}
```

Hàng đổi mới xuất bằng phiếu xuất SALE bình thường nên đi theo `export.exported`. Chuyển kho nội bộ không phát sinh
dòng fact_sales nào.

## 2. API báo cáo (gateway `/api/v1/...`, sheet API Nhật #62–70)

Mọi báo cáo nhận `warehouseIds` (lặp tham số hoặc `1,2`). Bỏ trống thì lấy mọi kho người xem được gán, hoặc toàn hệ
thống với người có quyền xem mọi kho. Truyền kho ngoài phạm vi trả về 403 `WAREHOUSE_FORBIDDEN`. Ngày theo dạng
`yyyy-MM-dd` và tính cả hai đầu.

| # | API | Tham số chính | Vai trò |
|---|---|---|---|
| 62 | `GET /reports/inventory` | `date` (bỏ trống = hiện tại), `groupBy=detail\|product\|warehouse\|group\|total`, `groupId`, `productId`, `hideZero` | đăng nhập |
| 63 | `GET /reports/import-export` | `from`, `to` (mặc định 30 ngày), `importBy=supplier\|product\|warehouse\|total`, `exportBy=customer\|product\|warehouse\|employee\|total` | ADMIN, MANAGER, ACCOUNTANT |
| 64 | `GET /reports/revenue` | `period=day\|week\|month\|quarter\|year`, `by=total\|product\|customer\|employee\|warehouse`, `from`, `to`, `limit` | ADMIN, MANAGER, ACCOUNTANT |
| 65 | `GET /reports/profit` | như #64, nhóm lãi cao nhất trước | ADMIN, MANAGER, ACCOUNTANT |
| 66 | `GET /reports/rentals` | `from`, `to`, `state=RETURNED\|NOT_RETURNED\|OVERDUE`, `rentalType=RENT\|LOAN` (kết quả có `truncated` khi chạm 2000 hợp đồng) | ADMIN, MANAGER, ACCOUNTANT |
| 67 | `GET /reports/debts` | `overdueDays` (bỏ trống = DEBT_OVERDUE_DAYS), `limit` | ADMIN, MANAGER, ACCOUNTANT |
| 68 | `GET /reports/warehouses/compare` | `date` (tồn), `from`, `to` (doanh thu, mặc định đầu tháng) | ADMIN, MANAGER, ACCOUNTANT |
| 69 | `GET /reports/transfers` | `from`, `to`, `fromWarehouseId`, `toWarehouseId`, `productId`, `statuses=PENDING\|APPROVED\|IN_TRANSIT\|RECEIVED\|DISCREPANCY\|COMPLETED\|CANCELLED`, `overdueDays` (bỏ trống = TRANSFER_OVERDUE_DAYS) | ADMIN, MANAGER, ACCOUNTANT |
| 70 | `GET /dashboard` | `days` (mặc định 7) | đăng nhập |

Ghi chú:
- #62: ngày hôm nay đọc tồn hiện tại từ inventory-service. Ngày trước đó đọc ảnh chụp 23:55 (`stock_snapshots`); nếu
  ngày đó chưa có ảnh thì dùng ảnh gần nhất trước nó, xem `dataDate`. Ảnh chụp trước bản V3 có `hold`, `damaged` = 0.
- #64/#65: doanh thu = SALE + RENT + RETURN_FEE + REFUND (REFUND là số âm). `bySourceType` tách riêng từng loại.
- #67, #70: khi một service nguồn lỗi, báo cáo vẫn trả các phần còn lại, còn tên service lỗi nằm trong `unavailable`.
- Ngưỡng tồn tối thiểu: ngưỡng riêng của kho (`product_warehouse_settings`) được ưu tiên. Kho không đặt riêng thì
  dùng ngưỡng chung `products.min_stock` của catalog, và chỉ xét ở những kho đã có dòng tồn của sản phẩm. Ngưỡng chung
  cache 2 phút theo tenant, timeout gọi catalog 2 s / 3 s. Catalog lỗi: `GET /stocks/low` chỉ trả theo ngưỡng riêng
  và có `meta.generalThresholdUnavailable = true`; `/internal/alerts` trả 503 để report-service giữ nguyên cảnh báo.
- Lỗi 4xx của service nguồn (vd `TENANT_NOT_FOUND`) được trả lại đúng mã; chỉ lỗi 5xx / mất kết nối mới thành 503.

## 3. Tiền thuê trong báo cáo (đã chốt với Quân, T41 / PR #27)

- `rental_contracts.total_rent` = Σ tiền đã chốt ở các lượt trả (rental V4). `/internal/rentals/report` trả
  `totalRent` = **tiền thuê đã phát sinh tới hôm nay**, giống `RentalContract.accruedRent` / `totalRent` của API phiếu:
  `total_rent` + (phiếu còn mở) Σ (qty − returned_qty) × giá/ngày × số ngày từ ngày bắt đầu tới min(hôm nay, hạn trả),
  tối thiểu 1 ngày. `outstanding = totalRent + penalty − paid`; lọc `unpaidOnly` dùng cùng biểu thức trong SQL, nên
  phiếu đang mở chưa trả lần nào (total_rent = 0) vẫn hiện nợ ở báo cáo cho thuê #66 và công nợ #67.
