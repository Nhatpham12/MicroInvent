-- procurement-service – version của số đã trả NCC do sales-service gửi (review PR #14):
-- chỉ ghi khi version mới hơn, bản đồng bộ cũ đến muộn không ghi đè số mới.
ALTER TABLE goods_receipts
  ADD COLUMN payment_version BIGINT NOT NULL DEFAULT 0 AFTER payment_status;
