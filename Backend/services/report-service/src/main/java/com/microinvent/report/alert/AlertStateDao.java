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

    public record State(String key, LocalDateTime firstSeenAt, LocalDateTime lastSentAt) {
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
        jdbc.query("SELECT alert_key, first_seen_at, last_sent_at FROM alert_states WHERE source IN ("
                + "?,".repeat(sources.size() - 1) + "?)", rs -> {
                    m.put(rs.getString(1), new State(rs.getString(1), rs.getObject(2, LocalDateTime.class),
                            rs.getObject(3, LocalDateTime.class)));
                }, sources.toArray());
        return m;
    }

    /** Ghi lần gửi (mới hoặc nhắc lại). */
    public void markSent(String source, AlertCandidate c, LocalDateTime now) {
        jdbc.update("""
                INSERT INTO alert_states (alert_key, source, type, warehouse_id, ref_type, ref_id, first_seen_at,
                                          last_seen_at, last_sent_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE last_seen_at = VALUES(last_seen_at), last_sent_at = VALUES(last_sent_at)
                """, c.key(), source, c.type(), c.warehouseId(), c.refType(), c.refId(), now,
                now, now);
    }

    /** Cảnh báo vẫn còn nhưng chưa tới lúc nhắc lại. */
    public void touch(String key, LocalDateTime now) {
        jdbc.update("UPDATE alert_states SET last_seen_at = ? WHERE alert_key = ?", now, key);
    }

    /** Nguồn đã quét xong mà không còn báo → xóa để lần sau xảy ra lại thì gửi lại. @return số dòng xóa */
    public int clearNotSeen(String source, LocalDateTime runStart) {
        return jdbc.update("DELETE FROM alert_states WHERE source = ? AND last_seen_at < ?", source,
                runStart);
    }
}
