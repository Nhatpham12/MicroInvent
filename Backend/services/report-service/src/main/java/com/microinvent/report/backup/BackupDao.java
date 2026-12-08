package com.microinvent.report.backup;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

/** Bảng backup_logs + tra danh sách database có thật trên MySQL (DB report của tenant hiện tại). */
@Repository
public class BackupDao {

    public record BackupLog(long id, String triggerType, String status, String filePath, String databases,
            Long sizeBytes, LocalDateTime startedAt, LocalDateTime finishedAt, Integer triggeredBy, String error) {
    }

    private static final String COLS = "id, trigger_type, status, file_path, databases_list, size_bytes, started_at, "
            + "finished_at, triggered_by, error";

    private final JdbcTemplate jdbc;

    public BackupDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insertRunning(String triggerType, Integer triggeredBy, LocalDateTime now) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(con -> {
            var ps = con.prepareStatement("INSERT INTO backup_logs (trigger_type, status, started_at, triggered_by) "
                    + "VALUES (?, 'RUNNING', ?, ?)", new String[] {"id"});
            ps.setString(1, triggerType);
            ps.setTimestamp(2, Timestamp.valueOf(now));
            if (triggeredBy == null) {
                ps.setNull(3, java.sql.Types.INTEGER);
            } else {
                ps.setInt(3, triggeredBy);
            }
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    public void markSuccess(long id, String filePath, String databases, long size, LocalDateTime now) {
        jdbc.update("UPDATE backup_logs SET status = 'SUCCESS', file_path = ?, databases_list = ?, size_bytes = ?, "
                + "finished_at = ?, error = NULL WHERE id = ?", filePath, databases, size, Timestamp.valueOf(now), id);
    }

    public void markFailed(long id, String databases, String error, LocalDateTime now) {
        jdbc.update("UPDATE backup_logs SET status = 'FAILED', databases_list = ?, error = ?, finished_at = ? "
                + "WHERE id = ? AND status = 'RUNNING'", databases, error, Timestamp.valueOf(now), id);
    }

    /** Bản RUNNING bị bỏ dở (instance chết giữa chừng) → FAILED. */
    public int failStale(LocalDateTime startedBefore, LocalDateTime now) {
        return jdbc.update("UPDATE backup_logs SET status = 'FAILED', error = ?, finished_at = ? "
                + "WHERE status = 'RUNNING' AND started_at < ?", "Backup bị gián đoạn (quá thời gian / restart)",
                Timestamp.valueOf(now), Timestamp.valueOf(startedBefore));
    }

    public Optional<BackupLog> find(long id) {
        return jdbc.query("SELECT " + COLS + " FROM backup_logs WHERE id = ?", BackupDao::map, id).stream()
                .findFirst();
    }

    public List<BackupLog> page(String status, String triggerType, int offset, int size) {
        StringBuilder sql = new StringBuilder("SELECT " + COLS + " FROM backup_logs WHERE 1=1");
        List<Object> args = new java.util.ArrayList<>();
        where(sql, args, status, triggerType);
        sql.append(" ORDER BY id DESC LIMIT ? OFFSET ?");
        args.add(size);
        args.add(offset);
        return jdbc.query(sql.toString(), BackupDao::map, args.toArray());
    }

    public long count(String status, String triggerType) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM backup_logs WHERE 1=1");
        List<Object> args = new java.util.ArrayList<>();
        where(sql, args, status, triggerType);
        Long n = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0 : n;
    }

    private static void where(StringBuilder sql, List<Object> args, String status, String triggerType) {
        if (status != null) {
            sql.append(" AND status = ?");
            args.add(status);
        }
        if (triggerType != null) {
            sql.append(" AND trigger_type = ?");
            args.add(triggerType);
        }
    }

    /** Database đang có trên server trong danh sách {@code names} (mysqldump lỗi nếu gặp DB không tồn tại). */
    public List<String> existingDatabases(List<String> names) {
        if (names.isEmpty()) {
            return List.of();
        }
        String in = String.join(",", java.util.Collections.nCopies(names.size(), "?"));
        return jdbc.queryForList("SELECT SCHEMA_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME IN (" + in
                + ") ORDER BY SCHEMA_NAME", String.class, names.toArray());
    }

    /** Câu CREATE TABLE của một bảng (tên đã kiểm tra ở service), null nếu không đọc được. */
    public String showCreateTable(String database, String table) {
        try {
            return jdbc.queryForObject("SHOW CREATE TABLE `" + database + "`.`" + table + "`",
                    (rs, i) -> rs.getString(2));
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static BackupLog map(ResultSet rs, int i) throws SQLException {
        long rawSize = rs.getLong("size_bytes");
        Long size = rs.wasNull() ? null : rawSize;
        int rawUser = rs.getInt("triggered_by");
        Integer user = rs.wasNull() ? null : rawUser;
        Timestamp fin = rs.getTimestamp("finished_at");
        return new BackupLog(rs.getLong("id"), rs.getString("trigger_type"), rs.getString("status"),
                rs.getString("file_path"), rs.getString("databases_list"), size,
                rs.getTimestamp("started_at").toLocalDateTime(), fin == null ? null : fin.toLocalDateTime(), user,
                rs.getString("error"));
    }
}
