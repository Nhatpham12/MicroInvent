-- T36: report-service đọc stock_movements theo (created_at, id) tăng dần (GET /internal/stock-movements/feed).
-- Số V5 vì V4 đã dùng cho chuyển kho (nhánh quan/w6) – merge quan/w6 trước nhánh này.
CREATE INDEX idx_mov_time_id ON stock_movements (created_at, id);
