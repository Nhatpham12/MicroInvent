-- report-service – T35 cảnh báo định kỳ, T36 read model báo cáo

-- ShedLock: job định kỳ chỉ chạy trên 1 instance report-service cho mỗi tenant (khóa nằm trong DB của tenant).
CREATE TABLE shedlock (
  name       VARCHAR(64)  NOT NULL PRIMARY KEY,
  lock_until TIMESTAMP(3) NOT NULL,
  locked_at  TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  locked_by  VARCHAR(255) NOT NULL
);

-- Cảnh báo đang còn hiệu lực đã gửi: chống gửi lặp mỗi lượt quét. Nguồn không còn báo (đã nhập thêm hàng, đã trả
-- nợ...) thì xóa dòng → lần sau xảy ra lại sẽ gửi lại. Còn hiệu lực quá repeat-hours thì nhắc lại.
CREATE TABLE alert_states (
  alert_key     VARCHAR(150) NOT NULL PRIMARY KEY,      -- type:warehouseId:refType:refId
  source        VARCHAR(20)  NOT NULL,                  -- inventory, sales, procurement, rental
  type          VARCHAR(30)  NOT NULL,
  warehouse_id  INT NULL,
  ref_type      VARCHAR(30)  NULL,
  ref_id        INT NULL,
  first_seen_at DATETIME NOT NULL,
  last_seen_at  DATETIME NOT NULL,
  last_sent_at  DATETIME NOT NULL,
  INDEX idx_alert_source_seen (source, last_seen_at)
);

-- Mốc đã nạp của từng luồng dữ liệu nguồn (vd stock-movements: created_at + id của dòng cuối đã nạp).
CREATE TABLE etl_cursors (
  name        VARCHAR(50) NOT NULL PRIMARY KEY,
  cursor_time DATETIME    NOT NULL,
  cursor_id   BIGINT      NOT NULL DEFAULT 0,
  updated_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

-- Nạp từ stock_movements của inventory-service: source_movement_id chống nạp trùng khi đọc lại khoảng chồng lấn.
ALTER TABLE fact_stock_movements
  ADD COLUMN source_movement_id BIGINT      NULL AFTER id,
  ADD COLUMN ref_type           VARCHAR(20) NULL AFTER movement_type,
  ADD COLUMN ref_id             INT         NULL AFTER ref_type,
  ADD COLUMN unit_cost          DECIMAL(18,2) NULL AFTER qty,
  ADD UNIQUE KEY uq_fsm_source (source_movement_id),
  ADD INDEX idx_fsm_ref (ref_type, ref_id);

-- fact_sales nạp từ event export.exported: một phiếu chỉ nạp 1 lần (chống event gửi lặp kèm processed_events).
-- line_no = thứ tự dòng trong phiếu (một phiếu có thể có 2 dòng cùng sản phẩm khác giá).
ALTER TABLE fact_sales
  ADD COLUMN line_no INT NOT NULL DEFAULT 0 AFTER source_id,
  ADD UNIQUE KEY uq_fs_source_line (source_type, source_id, line_no);

-- NCC của phiếu nhập (event receipt.confirmed) để báo cáo nhập theo NCC; điền vào fact_stock_movements
-- (ref_type = RECEIPT) dù event đến trước hay sau dòng biến động tồn.
CREATE TABLE receipt_suppliers (
  receipt_id  INT NOT NULL PRIMARY KEY,
  supplier_id INT NULL,
  warehouse_id INT NOT NULL,
  receipt_date DATE NULL
);
