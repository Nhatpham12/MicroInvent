package com.microinvent.report.readmodel;

import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Mốc đã nạp của từng luồng dữ liệu nguồn (bảng etl_cursors của tenant hiện tại). */
@Repository
public class EtlCursorDao {

    public record Cursor(LocalDateTime time, long id) {
    }

    private final JdbcTemplate jdbc;

    public EtlCursorDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Cursor> find(String name) {
        return jdbc.query("SELECT cursor_time, cursor_id FROM etl_cursors WHERE name = ?",
                (rs, i) -> new Cursor(rs.getObject(1, LocalDateTime.class), rs.getLong(2)), name).stream().findFirst();
    }

    public void save(String name, Cursor c) {
        jdbc.update("""
                INSERT INTO etl_cursors (name, cursor_time, cursor_id) VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE cursor_time = VALUES(cursor_time), cursor_id = VALUES(cursor_id)
                """, name, c.time(), c.id());
    }
}
