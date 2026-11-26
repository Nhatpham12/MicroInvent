-- rental-service – cho thuê / cho mượn (T41)

-- Giá vốn lúc xuất (inventory trả về khi commit) – kho nhận trả tính lại giá vốn bình quân; serial đã trả.
ALTER TABLE rental_items
  ADD COLUMN unit_cost        DECIMAL(18,2) NULL AFTER daily_rate,
  ADD COLUMN returned_serials JSON NULL AFTER serials;

-- Tổng tiền cọc đã trừ vào tiền phạt qua các lần trả.
ALTER TABLE rental_contracts
  ADD COLUMN deposit_deducted DECIMAL(18,2) NOT NULL DEFAULT 0 AFTER deposit_amount;

CREATE INDEX idx_rc_warehouse ON rental_contracts (warehouse_id, status);
CREATE INDEX idx_rc_customer ON rental_contracts (customer_id);
CREATE INDEX idx_rr_contract ON rental_returns (contract_id);

-- outbox_events theo cấu trúc OutboxWriter / OutboxRelay của tenant-starter (giống sales-service V2).
ALTER TABLE outbox_events
  ADD COLUMN event_id       CHAR(36)    NULL AFTER id,
  ADD COLUMN aggregate_type VARCHAR(30) NOT NULL DEFAULT 'RENTAL' AFTER event_type,
  ADD COLUMN last_error     TEXT        NULL;
UPDATE outbox_events SET event_id = UUID() WHERE event_id IS NULL;
ALTER TABLE outbox_events
  MODIFY event_id CHAR(36) NOT NULL,
  ADD UNIQUE KEY uq_outbox_event_id (event_id);
