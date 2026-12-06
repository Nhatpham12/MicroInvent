-- Chống tạo trùng cảnh báo khi bên gọi gửi lại (vd report-service hết thời gian chờ nhưng lần trước đã tạo xong).
-- Cùng người nhận + cùng dedupe_key thì chỉ có 1 dòng; NULL không bị ràng buộc.
ALTER TABLE notifications
  ADD COLUMN dedupe_key VARCHAR(190) NULL AFTER ref_id,
  ADD UNIQUE KEY uq_noti_user_dedupe (user_id, dedupe_key);
