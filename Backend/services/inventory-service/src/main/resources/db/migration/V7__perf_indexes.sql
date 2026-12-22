-- inventory-service – index cho tra cứu khi dữ liệu lớn (T51, đo ở Docs/Bao_cao_hieu_nang_W9_Quan.md).

-- Nhật ký biến động lọc theo sản phẩm (màn tồn kho, lịch sử 1 SP): trước đây quét cả bảng rồi sắp xếp.
CREATE INDEX idx_mov_prod_time ON stock_movements (product_id, created_at, id);

-- Danh sách serial theo kho: điều kiện "warehouse_id IN … OR last_warehouse_id IN …" cần index ở cả 2 cột
-- để MySQL gộp (index_merge union) thay vì quét cả bảng.
CREATE INDEX idx_items_last_wh ON stock_items (last_warehouse_id);

-- Tổng tồn / giá trị tồn từng kho (danh sách kho): đọc hết từ index, không phải đọc từng dòng tồn.
CREATE INDEX idx_bal_wh_value ON stock_balances (warehouse_id, qty_on_hand, avg_cost);
