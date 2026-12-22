-- Dữ liệu lớn để đo hiệu năng inventory-service (T51, SRS mục 8).
-- CHỈ chạy trên database tenant riêng cho đo (vd inventory_perf), KHÔNG chạy trên inventory_tigernet / môi trường thật.
-- Database phải đã qua Flyway (chạy service với TENANTS=...,perf một lần).
--
--   docker exec -i microinvent-mysql-1 mysql -uroot -proot inventory_perf < perf/inventory-perf-seed.sql
--
-- Quy mô (lớn hơn TigerNet thật nhiều lần):
--   20 kho · 5.000 sản phẩm · 100.000 dòng tồn · 200.000 serial · 1.000.000 dòng nhật ký biến động · 20.000 hàng giữ

SET SESSION cte_max_recursion_depth = 2000000;
SET FOREIGN_KEY_CHECKS = 0;
TRUNCATE stock_holds;
TRUNCATE stock_movements;
TRUNCATE stock_items;
TRUNCATE stock_balances;
TRUNCATE product_warehouse_settings;
DELETE FROM warehouses;
ALTER TABLE warehouses AUTO_INCREMENT = 1;
SET FOREIGN_KEY_CHECKS = 1;

DROP TABLE IF EXISTS perf_seq;
CREATE TABLE perf_seq (n INT PRIMARY KEY); -- bảng tạm thường: MySQL không cho tự JOIN bảng TEMPORARY
INSERT INTO perf_seq (n)
WITH RECURSIVE s(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM s WHERE n < 1000000)
SELECT n FROM s;

-- 20 kho; kho 1 mặc định
INSERT INTO warehouses (id, code, name, type, address, province, status, is_default)
SELECT n, CONCAT('PF', LPAD(n, 2, '0')), CONCAT('Kho đo tải ', n),
       IF(n = 1, 'MAIN', 'BRANCH'), CONCAT('Địa chỉ ', n), 'Hà Nội', 'ACTIVE', n = 1
FROM perf_seq WHERE n <= 20;

-- Tồn: 5.000 sản phẩm × 20 kho
INSERT INTO stock_balances (product_id, warehouse_id, qty_on_hand, qty_hold, qty_damaged, avg_cost)
SELECT p.n, w.n, 50 + (p.n * 7 + w.n * 13) % 200, (p.n + w.n) % 5, (p.n * w.n) % 3,
       100000 + (p.n % 100) * 1000
FROM perf_seq p JOIN perf_seq w ON w.n <= 20
WHERE p.n <= 5000;

-- Ngưỡng riêng: 1/10 số dòng, 1/4 trong đó dưới ngưỡng
INSERT INTO product_warehouse_settings (product_id, warehouse_id, min_stock)
SELECT product_id, warehouse_id, IF(product_id % 4 = 0, qty_on_hand + 10, 5)
FROM stock_balances WHERE product_id % 10 = 0;

-- Serial: 200.000 đơn vị của 1.000 sản phẩm đầu
INSERT INTO stock_items (product_id, warehouse_id, last_warehouse_id, serial, status, cost_price, receipt_id, received_at)
SELECT 1 + (n % 1000), 1 + (n % 20), 1 + (n % 20), CONCAT('PF-SN-', LPAD(n, 7, '0')),
       ELT(1 + (n % 10), 'AVAILABLE', 'AVAILABLE', 'AVAILABLE', 'AVAILABLE', 'AVAILABLE', 'AVAILABLE',
           'HOLD', 'SOLD', 'SOLD', 'DAMAGED'),
       100000, 1 + (n % 5000), NOW() - INTERVAL (n % 365) DAY
FROM perf_seq WHERE n <= 200000;
UPDATE stock_items SET warehouse_id = NULL WHERE status = 'SOLD';

-- Nhật ký biến động: 1.000.000 dòng trải trong 1 năm
INSERT INTO stock_movements (product_id, warehouse_id, movement_type, ref_type, ref_id, qty_change, qty_before,
                             qty_after, unit_cost, user_id, created_at)
SELECT 1 + (n % 5000), 1 + (n % 20),
       ELT(1 + (n % 4), 'IMPORT', 'EXPORT', 'TRANSFER_OUT', 'TRANSFER_IN'),
       ELT(1 + (n % 4), 'RECEIPT', 'EXPORT_SLIP', 'TRANSFER', 'TRANSFER'),
       1 + (n % 50000), IF(n % 4 IN (0, 3), 5, -5), 100, IF(n % 4 IN (0, 3), 105, 95), 100000, 1,
       NOW() - INTERVAL (n % 525600) MINUTE
FROM perf_seq;

-- Hàng giữ: 20.000 dòng, nửa đang ACTIVE
INSERT INTO stock_holds (product_id, warehouse_id, qty, held_by_user_id, ref_type, ref_id, status, expires_at)
SELECT 1 + (n % 5000), 1 + (n % 20), 1, 1, 'EXPORT_SLIP', n, IF(n % 2 = 0, 'ACTIVE', 'CONSUMED'),
       NOW() + INTERVAL (n % 72) HOUR
FROM perf_seq WHERE n <= 20000;

DROP TABLE perf_seq;
ANALYZE TABLE warehouses, stock_balances, stock_items, stock_movements, stock_holds, product_warehouse_settings;
