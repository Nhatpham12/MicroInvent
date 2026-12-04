-- sales-service – thanh toán (T34, sửa theo review PR #14)
-- Đặt V3 vì V2 là phiếu xuất của Quân (quan/w5): merge quan/w5 trước hoặc cùng lúc với nhánh này.

-- Idempotency-Key của request ghi thanh toán: gửi lại cùng key trả lại thanh toán cũ, không ghi lần 2.
ALTER TABLE payments
  ADD COLUMN idempotency_key VARCHAR(100) NULL AFTER note,
  ADD UNIQUE KEY uq_payment_idempotency (idempotency_key),
  ADD INDEX idx_pay_bank_ref (bank_ref);

-- Một dòng cho mỗi phiếu nhập đã có thanh toán NCC:
--  * khóa dòng (FOR UPDATE theo khóa chính) khi ghi thanh toán – chỉ chặn đúng phiếu đó;
--  * version tăng mỗi lần ghi, synced_version = version procurement đã nhận. version > synced_version
--    = còn phải đồng bộ, job ReceiptPaymentSyncJob gửi lại (tổng tính lại từ sổ payments lúc gửi).
CREATE TABLE receipt_payment_sync (
  receipt_id      INT PRIMARY KEY,
  version         BIGINT NOT NULL DEFAULT 0,
  synced_version  BIGINT NOT NULL DEFAULT 0,
  attempts        INT NOT NULL DEFAULT 0,
  last_error      VARCHAR(500) NULL,
  next_attempt_at DATETIME NULL,
  updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  INDEX idx_rps_pending (synced_version, version)
);
