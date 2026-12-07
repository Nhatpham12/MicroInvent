-- report-service – T45 API báo cáo / dashboard (W7)

-- Báo cáo tồn theo thời điểm cần đủ 6 cột (SRS 3.7.1): tồn thực, đang giữ, khả dụng, đang thuê/mượn, đang chuyển
-- đến, hư hỏng. Ảnh chụp cũ (trước V3) để 0 cho 2 cột mới.
ALTER TABLE stock_snapshots
  ADD COLUMN qty_hold    INT NOT NULL DEFAULT 0 AFTER qty_on_hand,
  ADD COLUMN qty_damaged INT NOT NULL DEFAULT 0 AFTER qty_hold;

-- Báo cáo doanh thu lọc theo loại nguồn (bán / thuê / phí đổi trả / hoàn tiền) trong khoảng ngày.
CREATE INDEX idx_fs_type_date ON fact_sales (source_type, sale_date);

-- Báo cáo nhập theo NCC / dashboard nhập 7 ngày: lọc movement_type + ngày.
CREATE INDEX idx_fsm_type_date ON fact_stock_movements (movement_type, movement_date);

-- Dashboard đếm cảnh báo đang còn hiệu lực theo kho.
CREATE INDEX idx_alert_wh ON alert_states (warehouse_id, type);
