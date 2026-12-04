-- report-service – sửa theo review PR #15: ghi trạng thái cảnh báo TRƯỚC khi gửi (last_sent_at NULL = chưa gửi
-- được, lượt sau gửi lại) và đếm số lần gửi để tạo khóa chống trùng gửi sang notification-service.
-- Đặt số 2.1 để không đụng V3 của các nhánh W7+ đang dựa trên nhánh này.
ALTER TABLE alert_states
  MODIFY last_sent_at DATETIME NULL,
  ADD COLUMN send_count INT NOT NULL DEFAULT 0 AFTER last_sent_at;
