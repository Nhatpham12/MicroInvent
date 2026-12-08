# Xuất file báo cáo, backup, nhật ký thao tác (W8, Nhật – T46, API #71–76)

Tất cả nằm ở report-service, gọi qua gateway `/api/v1/...` như các API báo cáo W7.

## 1. Xuất báo cáo Excel / PDF (#74–76)

Luồng cho FE (màn Báo cáo, nút "Xuất file"):

1. `POST /api/v1/reports/exports` → **202** + job `QUEUED`.
2. Gọi `GET /api/v1/reports/exports/{id}` mỗi 1–2 giây tới khi `status` là `DONE` (có `downloadUrl`) hoặc `FAILED`
   (có `error` để hiện cho người dùng).
3. `GET /api/v1/reports/exports/{id}/download` bằng `fetch` kèm token → lưu blob, tên file lấy từ `fileName`
   (hoặc header `Content-Disposition`).

```json
POST /api/v1/reports/exports
{
  "reportType": "revenue",            // inventory | import-export | revenue | profit | rentals | debts |
                                      // warehouse-compare | transfers
  "format": "xlsx",                   // xlsx | pdf
  "params": {                         // ĐÚNG tên query param của API báo cáo tương ứng (#62–69)
    "from": "2026-11-01", "to": "2026-11-30", "period": "week", "by": "product", "warehouseIds": [1, 2]
  }
}
```

- `params` có trường lạ (gõ sai tên) → 400; kho không có quyền → 403 ngay khi tạo job.
- Quyền: `inventory` mọi người đã đăng nhập; các loại còn lại ADMIN, MANAGER, ACCOUNTANT (giống API xem).
  Số liệu trong file đúng phạm vi kho của người tạo job.
- Mỗi người tối đa 3 job đang chờ / chạy, kể cả khi gửi nhiều request cùng lúc (vượt → 429). Job và file chỉ người tạo (hoặc ADMIN) xem / tải được.
- File giữ 24 giờ, sau đó job thành `EXPIRED` (tải → 404 "hết hạn"). `GET /api/v1/reports/exports` = 20 job gần nhất
  của tôi.
- Excel: sheet "Thông tin" (bộ lọc, người xuất, thời điểm) + mỗi bảng một sheet (số / tiền / ngày đúng kiểu, cố định
  dòng tiêu đề, có bộ lọc). PDF: A4 ngang, font DejaVu Sans nhúng sẵn nên hiện đúng tiếng Việt; mỗi bảng tối đa 5.000
  dòng (cần đủ thì xuất Excel). Khi xuất, giới hạn số dòng mặc định 1.000 (tối đa 5.000 qua `params.limit`).

Trạng thái job: `QUEUED → RUNNING → DONE | FAILED`, `DONE → EXPIRED`. Job treo quá 30 phút (restart giữa chừng) tự
thành `FAILED`.

## 2. Backup (#71–72, chỉ ADMIN)

- `POST /api/v1/admin/backups` → **202** + bản ghi `RUNNING`; đang có bản khác chạy → 409. FE gọi lại #71 để xem
  kết quả.
- `GET /api/v1/admin/backups?status=SUCCESS|FAILED|RUNNING&triggerType=AUTO|MANUAL&page=0&size=20` → lịch sử (mới
  nhất trước): `fileName`, `fileExists`, `databases`, `sizeBytes`, `durationSeconds`, `error`.
- Tự động: 02:00 hằng ngày (giờ VN), cấu hình `BACKUP_CRON`. Mỗi tenant một bản tại một thời điểm (khóa ShedLock).
- Nội dung: `mysqldump --single-transaction` các DB `<service>_<tenant>` đang có (identity, catalog, inventory,
  procurement, sales, rental, report, notification, file), nén `.sql.gz`. Giữ 14 ngày (`BACKUP_RETENTION_DAYS`).
- Docker: image report-service cài sẵn `mysql-client`; file nằm ở `Backend/backups/<tenant>/` trên máy chạy compose.
- Khôi phục: `gunzip -c backup_tigernet_....sql.gz | mysql -uroot -p` (file có sẵn `CREATE DATABASE` + `USE`).
  File không chứa dữ liệu bảng `shedlock` (khóa job) và các dòng `RUNNING` của `backup_logs`, nên restore xong vẫn
  backup được ngay. Lịch sử backup sau khi restore là lịch sử tại lúc tạo file (không có dòng của chính bản đó).
- File backup chứa toàn bộ dữ liệu tenant (kể cả hash mật khẩu) nên được tạo với quyền `600`; thư mục
  `Backend/backups/` trên máy chủ chỉ admin máy chủ được đọc.
- Sau khi khôi phục có thể chạy `redis-cli FLUSHALL` (không bắt buộc): Redis chỉ còn bucket giới hạn tốc độ; khóa
  idempotency của phiếu nhập / xuất đã kèm thời điểm tạo phiếu nên phiếu tạo lại trùng id không bị bỏ qua.
- Biến môi trường: `BACKUP_DIR`, `BACKUP_DB_USERNAME` / `BACKUP_DB_PASSWORD` (mặc định = `DB_USERNAME` /
  `DB_PASSWORD`), `MYSQLDUMP_PATH`, `MYSQLDUMP_EXTRA_ARGS` (vd `--column-statistics=0`), `BACKUP_ENABLED`.

## 3. Nhật ký thao tác (#73, ADMIN, MANAGER)

`GET /api/v1/audit-logs?from=2026-11-01&to=2026-11-30&userId=&username=&warehouseIds=1,2&service=&action=UPDATE&entity=PRODUCT&entityId=&page=0&size=20&sort=desc`

- Ngày gồm cả 2 đầu; `username`, `entityId` khớp đầu chuỗi; `action`, `entity` không phân biệt hoa thường.
- Mỗi dòng: `userId, username, warehouseId, warehouseCode, warehouseName, service, action, entity, entityId,
  before, after (JSON), ipAddress, createdAt`. `GET /api/v1/audit-logs/{id}` = một dòng.
- ADMIN (xem toàn hệ thống) thấy mọi dòng, kể cả không gắn kho (đăng nhập, danh mục). MANAGER chỉ thấy dòng của kho
  được gán.
- report-service tự ghi nhật ký `EXPORT / REPORT_EXPORT` (ai xuất báo cáo gì) và `BACKUP / BACKUP` (ai bấm backup).
- W10: identity-service ghi `LOGIN`, `LOCK`, `LOGOUT`, `CREATE/UPDATE/DISABLE/ENABLE/UNLOCK/ASSIGN_WAREHOUSES`,
  `CHANGE_PASSWORD/RESET_PASSWORD/ADMIN_RESET_PASSWORD` (entity `USER`), `UPDATE` (entity `SYSTEM_SETTING`);
  sales-service ghi `PAYMENT_IN/PAYMENT_OUT` (entity `PAYMENT`, có kho của chứng từ). Bảng đầy đủ:
  `Docs/uat/huong-dan-uat.md` mục 3.
