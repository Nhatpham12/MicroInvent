package com.microinvent.report.alert;

import com.microinvent.common.alert.AlertCandidate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Bảng alert_states của tenant hiện tại. Thời điểm ghi / đọc dạng LocalDateTime (giờ Việt Nam theo Clock của
 * report-service), driver không đổi múi giờ.
 */
@Repository
public class AlertStateDao {

    /** @param lastSentAt null = đã phát hiện nhưng chưa gửi được */
    public record State(String key, LocalDateTime firstSeenAt, LocalDateTime lastSentAt, int sendCount) {
    }

    private final JdbcTemplate jdbc;

    public AlertStateDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, State> findBySources(Collection<String> sources) {
        Map<String, State> m = new HashMap<>();
        if (sources.isEmpty()) {
            return m;
        }
        jdbc.query("SELECT alert_key, first_seen_at, last_sent_at, send_count FROM alert_states WHERE source IN ("
                + "?,".repeat(sources.size() - 1) + "?)", rs -> {
                    m.put(rs.getString(1), new State(rs.getString(1), rs.getObject(2, LocalDateTime.class),
                            rs.getObject(3, LocalDateTime.class), rs.getInt(4)));
                }, sources.toArray());
        return m;
    }

    /** Cảnh báo mới: ghi trạng thái "chưa gửi" trước khi gửi, để gửi lại dùng đúng khóa chống trùng. */
    public void insertPending(String source, AlertCandidate c, LocalDateTime now) {
        jdbc.update("""
                INSERT INTO alert_states (alert_key, source, type, warehouse_id, ref_type, ref_id, first_seen_at,
                                          last_seen_at, last_sent_at, send_count)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, NULL, 0)
                ON DUPLICATE KEY UPDATE last_seen_at = VALUES(last_seen_at)
                """, c.key(), source, c.type(), c.warehouseId(), c.refType(), c.refId(), now, now);
    }

    /** Gửi thành công (lần đầu hoặc nhắc lại). */
    public void markSent(String key, LocalDateTime now) {
        jdbc.update("""
                UPDATE alert_states SET last_seen_at = ?, last_sent_at = ?, send_count = send_count + 1
                 WHERE alert_key = ?
                """, now, now, key);
    }

    /** Cảnh báo vẫn còn (chưa tới lúc nhắc / chưa gửi được). */
    public void touch(String key, LocalDateTime now) {
        jdbc.update("UPDATE alert_states SET last_seen_at = ? WHERE alert_key = ?", now, key);
    }

    /** Nguồn đã quét xong mà không còn báo → xóa để lần sau xảy ra lại thì gửi lại. @return số dòng xóa */
    public int clearNotSeen(String source, LocalDateTime runStart) {
        return jdbc.update("DELETE FROM alert_states WHERE source = ? AND last_seen_at < ?", source, runStart);
    }
}
