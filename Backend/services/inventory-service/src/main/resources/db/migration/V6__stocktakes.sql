-- inventory-service – kiểm kê (T43)

-- Dòng kiểm kê: snapshot sản phẩm (catalog) lúc lập phiếu, cờ serial, kết quả điều chỉnh lúc duyệt.
-- adjusted_qty có thể khác diff_qty khi phiếu không khóa giao dịch (hàng có serial tính theo serial lúc duyệt).
ALTER TABLE stocktake_items
  ADD COLUMN product_snapshot JSON NULL AFTER product_id,
  ADD COLUMN has_serial       BOOLEAN NOT NULL DEFAULT FALSE AFTER product_snapshot,
  ADD COLUMN adjusted_qty     INT NULL AFTER diff_qty,
  ADD COLUMN serials_missing  JSON NULL AFTER scanned_serials,
  ADD COLUMN serials_found    JSON NULL AFTER serials_missing;

-- Danh sách theo kho / trạng thái; kiểm "mỗi kho chỉ 1 phiếu đang mở".
CREATE INDEX idx_st_wh_status ON stocktakes (warehouse_id, status);
