-- W8 (T46): job xuất báo cáo Excel/PDF, lịch sử backup, tra cứu nhật ký.

ALTER TABLE export_jobs
  MODIFY status ENUM('QUEUED','RUNNING','DONE','FAILED','EXPIRED') NOT NULL DEFAULT 'QUEUED',
  ADD COLUMN file_name   VARCHAR(255) NULL AFTER file_url,
  ADD COLUMN file_size   BIGINT NULL AFTER file_name,
  ADD COLUMN started_at  DATETIME NULL AFTER created_at,
  ADD COLUMN expires_at  DATETIME NULL AFTER finished_at,
  ADD INDEX idx_export_user (requested_by, created_at),
  ADD INDEX idx_export_status (status, created_at);

ALTER TABLE backup_logs
  ADD COLUMN databases_list VARCHAR(1000) NULL AFTER file_path,
  ADD INDEX idx_backup_started (started_at),
  ADD INDEX idx_backup_status (status, started_at);

-- Lọc nhật ký theo service / thao tác / đối tượng
ALTER TABLE audit_logs
  ADD INDEX idx_audit_entity (entity, entity_id, created_at),
  ADD INDEX idx_audit_action (action, created_at);
