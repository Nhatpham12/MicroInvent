package com.microinvent.report.report;

import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Câu đọc read model của report-service (fact_sales, fact_stock_movements, stock_snapshots, alert_states) cho API
 * báo cáo T45. Chỉ gộp theo ngày + một chiều; gộp tuần / tháng / quý / năm làm ở Java (ReportPeriod) để không phụ
 * thuộc hàm ngày riêng của MySQL.
 */
@Repository
public class ReportDao {

    /** Chiều gộp của fact_sales. */
    public enum SalesDim {
        TOTAL(null), PRODUCT("product_id"), CUSTOMER("customer_id"), EMPLOYEE("sales_user_id"),
        WAREHOUSE("warehouse_id");

        final String column;

        SalesDim(String column) {
            this.column = column;
        }

        public static SalesDim parse(String v, SalesDim fallback) {
            if (v == null || v.isBlank()) {
                return fallback;
            }
            try {
                return valueOf(v.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Chiều gộp không hợp lệ: " + v);
            }
        }
    }

    /** Chiều gộp của hàng nhập (fact_stock_movements IMPORT / RECEIPT). */
    public enum ImportDim {
        TOTAL(null), SUPPLIER("supplier_id"), PRODUCT("product_id"), WAREHOUSE("warehouse_id");

        final String column;

        ImportDim(String column) {
            this.column = column;
        }

        public static ImportDim parse(String v, ImportDim fallback) {
            if (v == null || v.isBlank()) {
                return fallback;
            }
            try {
                return valueOf(v.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Chiều gộp không hợp lệ: " + v);
            }
        }
    }

    /** @param key giá trị chiều gộp (null với TOTAL hoặc không xác định, vd khách lẻ) */
    public record DailyRow(LocalDate day, Integer key, long qty, BigDecimal amount, BigDecimal cost) {
    }

    public record SalesTypeRow(String sourceType, long qty, BigDecimal revenue, BigDecimal cost) {
    }

    public record SnapshotRow(Integer warehouseId, Integer productId, int qtyOnHand, int qtyHold, int qtyDamaged,
            int qtyAvailable, int qtyInTransit, int qtyRentedLoaned, BigDecimal stockValue) {
    }

    public record AlertCount(String type, int count) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public ReportDao(JdbcTemplate jdbc) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    /** Doanh thu theo ngày × chiều gộp, gồm cả 2 đầu khoảng; {@code sourceTypes} rỗng = mọi loại. */
    public List<DailyRow> salesDaily(ReportScope scope, LocalDate from, LocalDate to, Collection<String> sourceTypes,
            SalesDim dim) {
        if (scope.isEmpty()) {
            return List.of();
        }
        String key = dim.column == null ? "NULL" : dim.column;
        StringBuilder sql = new StringBuilder("SELECT sale_date, " + key + " AS k, SUM(qty), SUM(revenue), SUM(cost)"
                + " FROM fact_sales WHERE sale_date BETWEEN :from AND :to");
        MapSqlParameterSource p = range(from, to);
        scope(sql, p, scope, "warehouse_id");
        if (sourceTypes != null && !sourceTypes.isEmpty()) {
            sql.append(" AND source_type IN (:types)");
            p.addValue("types", sourceTypes);
        }
        sql.append(" GROUP BY sale_date").append(dim.column == null ? "" : ", " + dim.column)
                .append(" ORDER BY sale_date");
        return jdbc.query(sql.toString(), p, (rs, i) -> new DailyRow(rs.getDate(1).toLocalDate(),
                (Integer) rs.getObject(2, Integer.class), rs.getLong(3), nz(rs.getBigDecimal(4)),
                nz(rs.getBigDecimal(5))));
    }

    /** Doanh thu theo loại nguồn (bán / thuê / phí đổi trả / hoàn tiền) trong khoảng. */
    public List<SalesTypeRow> salesByType(ReportScope scope, LocalDate from, LocalDate to) {
        if (scope.isEmpty()) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder("SELECT source_type, SUM(qty), SUM(revenue), SUM(cost) FROM fact_sales"
                + " WHERE sale_date BETWEEN :from AND :to");
        MapSqlParameterSource p = range(from, to);
        scope(sql, p, scope, "warehouse_id");
        sql.append(" GROUP BY source_type ORDER BY source_type");
        return jdbc.query(sql.toString(), p, (rs, i) -> new SalesTypeRow(rs.getString(1), rs.getLong(2),
                nz(rs.getBigDecimal(3)), nz(rs.getBigDecimal(4))));
    }

    /**
     * Hàng nhập mua theo ngày × chiều gộp: biến động IMPORT của phiếu nhập NCC (không tính chuyển kho nội bộ, trả
     * hàng, điều chỉnh – SRS 3.7.2). amount = giá trị nhập (SL × giá vốn lúc nhập).
     */
    public List<DailyRow> importsDaily(ReportScope scope, LocalDate from, LocalDate to, ImportDim dim) {
        if (scope.isEmpty()) {
            return List.of();
        }
        String key = dim.column == null ? "NULL" : dim.column;
        StringBuilder sql = new StringBuilder("SELECT movement_date, " + key + " AS k, SUM(qty), SUM(value), 0"
                + " FROM fact_stock_movements WHERE movement_type = 'IMPORT' AND ref_type = 'RECEIPT'"
                + " AND movement_date BETWEEN :from AND :to");
        MapSqlParameterSource p = range(from, to);
        scope(sql, p, scope, "warehouse_id");
        sql.append(" GROUP BY movement_date").append(dim.column == null ? "" : ", " + dim.column)
                .append(" ORDER BY movement_date");
        return jdbc.query(sql.toString(), p, (rs, i) -> new DailyRow(rs.getDate(1).toLocalDate(),
                (Integer) rs.getObject(2, Integer.class), rs.getLong(3), nz(rs.getBigDecimal(4)),
                nz(rs.getBigDecimal(5))));
    }

    /** Ngày chụp tồn gần nhất không sau {@code day} (null nếu chưa có). */
    public LocalDate latestSnapshotDate(LocalDate day) {
        Date d = jdbc.queryForObject("SELECT MAX(snapshot_date) FROM stock_snapshots WHERE snapshot_date <= :d",
                new MapSqlParameterSource("d", Date.valueOf(day)), Date.class);
        return d == null ? null : d.toLocalDate();
    }

    public List<SnapshotRow> snapshot(LocalDate day, ReportScope scope) {
        if (scope.isEmpty()) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder("""
                SELECT warehouse_id, product_id, qty_on_hand, qty_hold, qty_damaged, qty_available, qty_in_transit,
                       qty_rented_loaned, stock_value
                  FROM stock_snapshots WHERE snapshot_date = :d""");
        MapSqlParameterSource p = new MapSqlParameterSource("d", Date.valueOf(day));
        scope(sql, p, scope, "warehouse_id");
        sql.append(" ORDER BY warehouse_id, product_id");
        return jdbc.query(sql.toString(), p, (rs, i) -> new SnapshotRow(rs.getInt(1), rs.getInt(2), rs.getInt(3),
                rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getInt(8), nz(rs.getBigDecimal(9))));
    }

    /** Cảnh báo đang còn hiệu lực (alert_states, T35) theo loại; cảnh báo không gắn kho chỉ tính khi xem mọi kho. */
    public List<AlertCount> activeAlerts(ReportScope scope) {
        if (scope.isEmpty()) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder("SELECT type, COUNT(*) FROM alert_states WHERE 1 = 1");
        MapSqlParameterSource p = new MapSqlParameterSource();
        scope(sql, p, scope, "warehouse_id");
        sql.append(" GROUP BY type ORDER BY type");
        return jdbc.query(sql.toString(), p, (rs, i) -> new AlertCount(rs.getString(1), rs.getInt(2)));
    }

    private static MapSqlParameterSource range(LocalDate from, LocalDate to) {
        return new MapSqlParameterSource().addValue("from", Date.valueOf(from)).addValue("to", Date.valueOf(to));
    }

    private static void scope(StringBuilder sql, MapSqlParameterSource p, ReportScope scope, String column) {
        if (!scope.all()) {
            sql.append(" AND ").append(column).append(" IN (:wh)");
            p.addValue("wh", scope.ids());
        }
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
