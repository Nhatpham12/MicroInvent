-- inventory-service – kiểm kê (T43, sửa theo review PR #26): số hệ thống lấy lại lúc đếm từng dòng.
-- Số V6_1 (giữa V6 và V7 của nhánh quan/w9) để không phải sửa V6 đã chạy ở DB dev.
-- counted_at: lúc nhập số đếm (system_qty được ghi lại theo tồn lúc này).
-- serials_expected: serial đang ở kho lúc đếm – lúc duyệt chỉ ghi nhận mất trong các serial này.
ALTER TABLE stocktake_items
  ADD COLUMN counted_at       DATETIME NULL AFTER actual_qty,
  ADD COLUMN serials_expected JSON NULL AFTER scanned_serials;
