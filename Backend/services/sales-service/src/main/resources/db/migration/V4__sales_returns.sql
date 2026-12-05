-- sales-service – đổi / trả hàng (T42)

-- Giá trị hàng trả / hàng đổi (gồm VAT theo phiếu gốc), số khách phải trả thêm; người / lúc hoàn tất.
ALTER TABLE sales_returns
  ADD COLUMN return_value   DECIMAL(18,2) NOT NULL DEFAULT 0 AFTER days_since_delivery,
  ADD COLUMN exchange_value DECIMAL(18,2) NOT NULL DEFAULT 0 AFTER return_value,
  ADD COLUMN amount_due     DECIMAL(18,2) NOT NULL DEFAULT 0 AFTER refund_amount,
  ADD COLUMN completed_by   INT NULL AFTER created_by,
  ADD COLUMN completed_at   DATETIME NULL AFTER completed_by;

-- Đơn giá bán / giá vốn của dòng trả (lấy từ phiếu xuất gốc lúc lập phiếu).
ALTER TABLE sales_return_items
  ADD COLUMN unit_price DECIMAL(18,2) NOT NULL DEFAULT 0 AFTER qty,
  ADD COLUMN unit_cost  DECIMAL(18,2) NULL AFTER unit_price;

CREATE INDEX idx_sr_status ON sales_returns (status, return_warehouse_id);
