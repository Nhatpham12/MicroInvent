package com.microinvent.report.export;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

/** Bảng export_jobs (DB report của tenant hiện tại). Thời gian ghi bằng Clock của app (giờ VN), không dùng NOW(). */
@Repository
public class ExportJobDao {

    public record Job(long id, String reportType, String params, String format, String status, String fileUrl,
            String fileName, Long fileSize, String error, int requestedBy, LocalDateTime createdAt,
            LocalDateTime startedAt, LocalDateTime finishedAt, LocalDateTime expiresAt) {
    }

    private static final String COLS = "id, report_type, params, format, status, file_url, file_name, file_size, "
            + "error, requested_by, created_at, started_at, finished_at, expires_at";

    private final JdbcTemplate jdbc;

    public ExportJobDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(String reportType, String paramsJson, String format, int requestedBy, LocalDateTime now) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(con -> {
            var ps = con.prepareStatement("INSERT INTO export_jobs (report_type, params, format, status, "
                    + "requested_by, created_at) VALUES (?, ?, ?, 'QUEUED', ?, ?)", new String[] {"id"});
            ps.setString(1, reportType);
            ps.setString(2, paramsJson);
            ps.setString(3, format);
            ps.setInt(4, requestedBy);
            ps.setTimestamp(5, Timestamp.valueOf(now));
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    public Optional<Job> find(long id) {
        return jdbc.query("SELECT " + COLS + " FROM export_jobs WHERE id = ?", ExportJobDao::map, id).stream()
                .findFirst();
    }

    public List<Job> recentOf(int userId, int limit) {
        return jdbc.query("SELECT " + COLS + " FROM export_jobs WHERE requested_by = ? ORDER BY id DESC LIMIT ?",
                ExportJobDao::map, userId, limit);
    }

    public int countActive(int userId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM export_jobs WHERE requested_by = ? "
                + "AND status IN ('QUEUED','RUNNING')", Integer.class, userId);
        return n == null ? 0 : n;
    }

    /** @return false nếu job không còn QUEUED (đã bị đánh dấu lỗi / chạy ở nơi khác) */
    public boolean markRunning(long id, LocalDateTime now) {
        return jdbc.update("UPDATE export_jobs SET status = 'RUNNING', started_at = ? WHERE id = ? "
                + "AND status = 'QUEUED'", Timestamp.valueOf(now), id) == 1;
    }

    public void markDone(long id, String fileUrl, String fileName, long size, LocalDateTime now,
            LocalDateTime expiresAt) {
        jdbc.update("UPDATE export_jobs SET status = 'DONE', file_url = ?, file_name = ?, file_size = ?, "
                + "finished_at = ?, expires_at = ?, error = NULL WHERE id = ?", fileUrl, fileName, size,
                Timestamp.valueOf(now), Timestamp.valueOf(expiresAt), id);
    }

    public void markFailed(long id, String error, LocalDateTime now) {
        jdbc.update("UPDATE export_jobs SET status = 'FAILED', error = ?, finished_at = ? WHERE id = ? "
                + "AND status IN ('QUEUED','RUNNING')", error, Timestamp.valueOf(now), id);
    }

    /** Job treo (instance chết / restart giữa chừng) → FAILED. */
    public int failStale(LocalDateTime createdBefore, LocalDateTime now) {
        return jdbc.update("UPDATE export_jobs SET status = 'FAILED', error = ?, finished_at = ? "
                + "WHERE status IN ('QUEUED','RUNNING') AND created_at < ?",
                "Job bị gián đoạn (service khởi động lại), vui lòng xuất lại", Timestamp.valueOf(now),
                Timestamp.valueOf(createdBefore));
    }

    public List<Job> expired(LocalDateTime now, int limit) {
        return jdbc.query("SELECT " + COLS + " FROM export_jobs WHERE status = 'DONE' AND expires_at < ? "
                + "ORDER BY id LIMIT ?", ExportJobDao::map, Timestamp.valueOf(now), limit);
    }

    public void markExpired(long id) {
        jdbc.update("UPDATE export_jobs SET status = 'EXPIRED', file_url = NULL WHERE id = ? AND status = 'DONE'",
                id);
    }

    private static Job map(ResultSet rs, int i) throws SQLException {
        long rawSize = rs.getLong("file_size");
        Long size = rs.wasNull() ? null : rawSize;
        return new Job(rs.getLong("id"), rs.getString("report_type"), rs.getString("params"),
                rs.getString("format"), rs.getString("status"), rs.getString("file_url"), rs.getString("file_name"),
                size, rs.getString("error"), rs.getInt("requested_by"),
                ts(rs, "created_at"), ts(rs, "started_at"), ts(rs, "finished_at"), ts(rs, "expires_at"));
    }

    private static LocalDateTime ts(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toLocalDateTime();
    }
}
