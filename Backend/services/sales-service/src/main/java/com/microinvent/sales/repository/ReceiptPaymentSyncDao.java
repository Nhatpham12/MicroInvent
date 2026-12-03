package com.microinvent.sales.repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Bảng receipt_payment_sync (V3): khóa theo từng phiếu nhập khi ghi thanh toán NCC và trạng thái đồng bộ số đã
 * trả sang procurement (version / synced_version).
 */
@Repository
public class ReceiptPaymentSyncDao {

    private final JdbcTemplate jdbc;

    public ReceiptPaymentSyncDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Tạo dòng của phiếu nếu chưa có. Gọi NGOÀI transaction ghi thanh toán (tự commit), để sau đó
     * {@link #lock} chỉ khóa đúng một dòng theo khóa chính – không khóa khoảng trống làm chặn phiếu khác.
     */
    public void ensureRow(Integer receiptId) {
        jdbc.update("INSERT IGNORE INTO receipt_payment_sync (receipt_id) VALUES (?)", receiptId);
    }

    /** Khóa dòng của phiếu tới hết transaction; trả version hiện tại. */
    public long lock(Integer receiptId) {
        Long v = jdbc.queryForObject("SELECT version FROM receipt_payment_sync WHERE receipt_id = ? FOR UPDATE",
                Long.class, receiptId);
        return v == null ? 0 : v;
    }

    /** Tăng version sau khi ghi thanh toán (trong transaction đang khóa dòng); trả version mới. */
    public long bumpVersion(Integer receiptId, long current) {
        jdbc.update("UPDATE receipt_payment_sync SET version = ?, next_attempt_at = NULL WHERE receipt_id = ?",
                current + 1, receiptId);
        return current + 1;
    }

    public long version(Integer receiptId) {
        List<Long> v = jdbc.queryForList("SELECT version FROM receipt_payment_sync WHERE receipt_id = ?",
                Long.class, receiptId);
        return v.isEmpty() || v.get(0) == null ? 0 : v.get(0);
    }

    public void markSynced(Integer receiptId, long version) {
        jdbc.update("""
                UPDATE receipt_payment_sync
                   SET synced_version = GREATEST(synced_version, ?), attempts = 0, last_error = NULL,
                       next_attempt_at = NULL
                 WHERE receipt_id = ?
                """, version, receiptId);
    }

    /** Ghi lỗi và hẹn lần thử sau: 1, 2, 4, 8… phút, tối đa 30 phút (attempts đã tăng khi tính hẹn). */
    public void markFailed(Integer receiptId, String error, LocalDateTime now) {
        jdbc.update("""
                UPDATE receipt_payment_sync
                   SET attempts = attempts + 1, last_error = ?,
                       next_attempt_at = DATE_ADD(?, INTERVAL LEAST(1800, 30 * POW(2, LEAST(attempts, 6))) SECOND)
                 WHERE receipt_id = ?
                """, error == null ? null : error.substring(0, Math.min(error.length(), 500)),
                Timestamp.valueOf(now), receiptId);
    }

    /** Phiếu còn phải đồng bộ (version > synced_version) đã tới hẹn thử lại. */
    public List<Integer> pending(LocalDateTime now, int limit) {
        return jdbc.queryForList("""
                SELECT receipt_id FROM receipt_payment_sync
                 WHERE version > synced_version AND (next_attempt_at IS NULL OR next_attempt_at <= ?)
                 ORDER BY updated_at, receipt_id LIMIT ?
                """, Integer.class, Timestamp.valueOf(now), limit);
    }
}
