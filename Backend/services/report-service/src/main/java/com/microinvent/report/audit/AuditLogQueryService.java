package com.microinvent.report.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.PageResponse;
import com.microinvent.report.client.ReportSourceClients;
import com.microinvent.report.report.NameLookup;
import com.microinvent.report.report.ReportScope;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

/**
 * Tra cứu nhật ký thao tác (API #73, SRS 3.1.2): ai, làm gì, trên đối tượng nào, tại kho nào, khi nào. Người xem
 * toàn hệ thống (ADMIN) thấy mọi dòng kể cả thao tác không gắn kho (đăng nhập, danh mục); người chỉ được gán một số
 * kho chỉ thấy dòng của các kho đó.
 */
@Service
public class AuditLogQueryService {

    /** Điều kiện lọc; ngày gồm cả 2 đầu. username / entityId so khớp đầu chuỗi. */
    public record Filter(LocalDate from, LocalDate to, Integer userId, String username, List<Integer> warehouseIds,
            String service, String action, String entity, String entityId) {
    }

    public record AuditLogView(long id, Integer userId, String username, Integer warehouseId, String warehouseCode,
            String warehouseName, String service, String action, String entity, String entityId, JsonNode before,
            JsonNode after, String ipAddress, LocalDateTime createdAt) {
    }

    private static final String COLS = "id, user_id, username, warehouse_id, service, action, entity, entity_id, "
            + "before_data, after_data, ip_address, created_at";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final NameLookup names;

    public AuditLogQueryService(JdbcTemplate jdbc, ObjectMapper mapper, NameLookup names) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.names = names;
    }

    public PageResponse<AuditLogView> search(Filter f, int page, int size, String sortDir) {
        if (page < 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "page phải ≥ 0");
        }
        if (f.from() != null && f.to() != null && f.from().isAfter(f.to())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "from phải trước hoặc bằng to");
        }
        int s = Math.max(1, Math.min(size, 100));
        long offset = (long) page * s;
        if (offset > Integer.MAX_VALUE) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "page quá lớn");
        }
        String dir = direction(sortDir);
        ReportScope scope = ReportScope.of(f.warehouseIds());
        if (scope.isEmpty()) {
            return new PageResponse<>(List.of(), page, s, 0, 0);
        }
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (!scope.all()) {
            where.append(" AND warehouse_id IN (").append(String.join(",", Collections.nCopies(scope.ids().size(),
                    "?"))).append(")");
            args.addAll(scope.list());
        }
        if (f.from() != null) {
            where.append(" AND created_at >= ?");
            args.add(Timestamp.valueOf(f.from().atStartOfDay()));
        }
        if (f.to() != null) {
            where.append(" AND created_at < ?");
            args.add(Timestamp.valueOf(f.to().plusDays(1).atStartOfDay()));
        }
        eq(where, args, "user_id", f.userId());
        prefix(where, args, "username", f.username());
        eq(where, args, "service", blankToNull(f.service()));
        eq(where, args, "action", upper(f.action()));
        eq(where, args, "entity", upper(f.entity()));
        prefix(where, args, "entity_id", f.entityId());

        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs" + where, Long.class, args.toArray());
        long t = total == null ? 0 : total;
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(s);
        pageArgs.add((int) offset);
        Map<Integer, ReportSourceClients.Warehouse> warehouses = names.warehouses();
        List<AuditLogView> rows = jdbc.query("SELECT " + COLS + " FROM audit_logs" + where + " ORDER BY created_at "
                + dir + ", id " + dir + " LIMIT ? OFFSET ?", mapper(warehouses), pageArgs.toArray());
        return new PageResponse<>(rows, page, s, t, (int) ((t + s - 1) / s));
    }

    public AuditLogView get(long id) {
        List<AuditLogView> rows = jdbc.query("SELECT " + COLS + " FROM audit_logs WHERE id = ?",
                mapper(names.warehouses()), id);
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy nhật ký " + id);
        }
        AuditLogView v = rows.get(0);
        ReportScope scope = ReportScope.of(null);
        if (!scope.all() && !scope.contains(v.warehouseId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy nhật ký " + id);
        }
        return v;
    }

    private RowMapper<AuditLogView> mapper(Map<Integer, ReportSourceClients.Warehouse> warehouses) {
        return (ResultSet rs, int i) -> {
            int rawUser = rs.getInt("user_id");
            Integer user = rs.wasNull() ? null : rawUser;
            int rawWh = rs.getInt("warehouse_id");
            Integer wh = rs.wasNull() ? null : rawWh;
            ReportSourceClients.Warehouse w = wh == null ? null : warehouses.get(wh);
            return new AuditLogView(rs.getLong("id"), user, rs.getString("username"), wh,
                    w == null ? null : w.code(), w == null ? null : w.name(), rs.getString("service"),
                    rs.getString("action"), rs.getString("entity"), rs.getString("entity_id"),
                    json(rs, "before_data"), json(rs, "after_data"), rs.getString("ip_address"),
                    rs.getTimestamp("created_at").toLocalDateTime());
        };
    }

    private JsonNode json(ResultSet rs, String col) throws SQLException {
        String s = rs.getString(col);
        if (s == null) {
            return null;
        }
        try {
            return mapper.readTree(s);
        } catch (Exception ex) {
            return mapper.getNodeFactory().textNode(s);
        }
    }

    private static void eq(StringBuilder where, List<Object> args, String col, Object v) {
        if (v != null) {
            where.append(" AND ").append(col).append(" = ?");
            args.add(v);
        }
    }

    /** LIKE 'abc%' – escape ký tự đại diện của người dùng. */
    private static void prefix(StringBuilder where, List<Object> args, String col, String v) {
        String s = blankToNull(v);
        if (s != null) {
            where.append(" AND ").append(col).append(" LIKE ? ESCAPE '!'");
            args.add(s.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
        }
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static String upper(String v) {
        String s = blankToNull(v);
        return s == null ? null : s.toUpperCase(Locale.ROOT);
    }

    private static String direction(String v) {
        if (v == null || v.isBlank() || v.equalsIgnoreCase("desc")) {
            return "DESC";
        }
        if (v.equalsIgnoreCase("asc")) {
            return "ASC";
        }
        throw new BusinessException(ErrorCode.BAD_REQUEST, "sort chỉ nhận asc hoặc desc");
    }
}
