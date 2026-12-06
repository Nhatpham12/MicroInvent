-- inventory-service – chuyển kho 8 trạng thái (T33)

-- Dòng phiếu: giá vốn lúc xuất (để kho đích tính lại giá vốn bình quân), số hỏng và serial hỏng lúc nhận.
ALTER TABLE stock_transfer_items
  ADD COLUMN unit_cost       DECIMAL(18,2) NULL AFTER qty_sent,
  ADD COLUMN qty_damaged     INT NOT NULL DEFAULT 0 AFTER qty_received,
  ADD COLUMN serials_damaged JSON NULL AFTER serials_received;

-- Serial mất trên đường (xử lý sai lệch "ghi nhận mất").
ALTER TABLE stock_items
  MODIFY status ENUM('AVAILABLE','HOLD','IN_TRANSIT','RENTED','LOANED','SOLD','DAMAGED','RETURNED_TO_SUPPLIER','LOST')
    NOT NULL DEFAULT 'AVAILABLE';

-- Danh sách chuyển đi / chuyển đến theo kho.
CREATE INDEX idx_tf_from ON stock_transfers (from_warehouse_id, status);
CREATE INDEX idx_tf_to ON stock_transfers (to_warehouse_id, status);
CREATE INDEX idx_tfd_transfer ON transfer_discrepancies (transfer_id);

-- outbox_events theo cấu trúc OutboxWriter / OutboxRelay của tenant-starter (event transfer.*), giống sales-service V2.
ALTER TABLE outbox_events
  ADD COLUMN event_id       CHAR(36)    NULL AFTER id,
  ADD COLUMN aggregate_type VARCHAR(30) NOT NULL DEFAULT 'TRANSFER' AFTER event_type,
  ADD COLUMN last_error     TEXT        NULL;
UPDATE outbox_events SET event_id = UUID() WHERE event_id IS NULL;
ALTER TABLE outbox_events
  MODIFY event_id CHAR(36) NOT NULL,
  ADD UNIQUE KEY uq_outbox_event_id (event_id);
