package com.microinvent.inventory.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Câu đọc cho report-service (T35 cảnh báo, T36 read model) bằng JDBC: chỉ đọc, không đụng tới entity / luồng ghi
 * của tồn kho. Cột do DB tự ghi (updated_at) so với NOW() / CURDATE() của MySQL cho cùng múi giờ. Thời điểm đọc ra
 * bằng {@code getObject(LocalDateTime)} – đúng giờ ghi trong DB (giờ Việt Nam), không đổi theo múi giờ của JVM, nên
 * ngày của biến động tồn không lệch khi JVM chạy UTC.
 */
@Repository
public class ReportSourceDao {

    private final JdbcTemplate jdbc;

    public ReportSourceDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ cảnh báo (T35)

    public record HoldRow(Long id, Integer productId, Integer warehouseId, String warehouseCode, int qty,
            String customerName, LocalDateTime expiresAt) {
    }

    /**
     * Lượt giữ ACTIVE sẽ hết hạn trong {@code withinHours} giờ tới (chưa hết hạn). expires_at do HoldService ghi
     * theo Clock của ứng dụng nên so với {@code now} của ứng dụng (cùng cách HoldExpiryJob), không dùng NOW() của DB.
     */
    public List<HoldRow> expiringHolds(LocalDateTime now, int withinHours) {
        return jdbc.query("""
                SELECT h.id, h.product_id, h.warehouse_id, w.code, h.qty, h.customer_name, h.expires_at
                  FROM stock_holds h JOIN warehouses w ON w.id = h.warehouse_id
                 WHERE h.status = 'ACTIVE' AND h.expires_at IS NOT NULL
                   AND h.expires_at > ? AND h.expires_at <= ?
                 ORDER BY h.expires_at, h.id
                """, (rs, i) -> new HoldRow(rs.getLong(1), rs.getInt(2), rs.getInt(3), rs.getString(4), rs.getInt(5),
                rs.getString(6), rs.getObject(7, LocalDateTime.class)), now, now.plusHours(withinHours));
    }

    public record TransferRow(Integer id, String code, String status, Integer fromWarehouseId, String fromCode,
            Integer toWarehouseId, String toCode, LocalDateTime shippedAt, LocalDate expectedDate,
            LocalDateTime updatedAt) {
    }

    private static final String TRANSFER_SELECT = """
            SELECT t.id, t.code, t.status, t.from_warehouse_id, wf.code, t.to_warehouse_id, wt.code, t.shipped_at,
                   t.expected_date, t.updated_at
              FROM stock_transfers t
              JOIN warehouses wf ON wf.id = t.from_warehouse_id
              JOIN warehouses wt ON wt.id = t.to_warehouse_id
            """;

    /**
     * Phiếu đang chuyển quá hạn: qua ngày dự kiến đến, không ghi ngày dự kiến thì đã đi quá {@code overdueDays}
     * ngày (TRANSFER_OVERDUE_DAYS).
     */
    public List<TransferRow> overdueTransfers(int overdueDays) {
        return jdbc.query(TRANSFER_SELECT + """
                 WHERE t.status = 'IN_TRANSIT'
                   AND ((t.expected_date IS NOT NULL AND t.expected_date < CURDATE())
                     OR (t.expected_date IS NULL AND t.shipped_at IS NOT NULL
                         AND t.shipped_at < NOW() - INTERVAL ? DAY))
                 ORDER BY t.id
                """, ReportSourceDao::transfer, overdueDays);
    }

    /** Phiếu chuyển đang sai lệch (nhận thiếu / hỏng / thừa) chưa xử lý xong. */
    public List<TransferRow> discrepancyTransfers() {
        return jdbc.query(TRANSFER_SELECT + " WHERE t.status = 'DISCREPANCY' ORDER BY t.id", ReportSourceDao::transfer);
    }

    /** Phiếu chuyển chờ duyệt quá {@code hours} giờ (tính từ lần sửa cuối). */
    public List<TransferRow> pendingTransfers(int hours) {
        return jdbc.query(TRANSFER_SELECT + """
                 WHERE t.status = 'PENDING' AND t.updated_at < NOW() - INTERVAL ? HOUR
                 ORDER BY t.id
                """, ReportSourceDao::transfer, hours);
    }

    public record StocktakeRow(Integer id, String code, Integer warehouseId, String warehouseCode) {
    }

    /** Phiếu kiểm kê chờ duyệt quá {@code hours} giờ. */
    public List<StocktakeRow> pendingStocktakes(int hours) {
        return jdbc.query("""
                SELECT s.id, s.code, s.warehouse_id, w.code
                  FROM stocktakes s JOIN warehouses w ON w.id = s.warehouse_id
                 WHERE s.status = 'PENDING_APPROVAL' AND s.updated_at < NOW() - INTERVAL ? HOUR
                 ORDER BY s.id
                """, (rs, i) -> new StocktakeRow(rs.getInt(1), rs.getString(2), rs.getInt(3), rs.getString(4)), hours);
    }

    /** Mã kho theo id (để ghi vào nội dung cảnh báo). */
    public Map<Integer, String> warehouseCodes() {
        Map<Integer, String> m = new HashMap<>();
        jdbc.query("SELECT id, code FROM warehouses", rs -> {
            m.put(rs.getInt(1), rs.getString(2));
        });
        return m;
    }

    /** Kho đang hoạt động – kho SUSPENDED / CLOSED không nhập hàng nên không nhắc tồn dưới ngưỡng. */
    public Set<Integer> activeWarehouseIds() {
        return new HashSet<>(jdbc.queryForList("SELECT id FROM warehouses WHERE status = 'ACTIVE'", Integer.class));
    }

    // ------------------------------------------------------------------ read model (T36)

    public record MovementRow(Long id, Integer productId, Integer warehouseId, Long stockItemId, String movementType,
            String refType, Integer refId, int qtyChange, BigDecimal unitCost, Integer supplierId, Integer userId,
            LocalDateTime createdAt) {
    }

    /**
     * Lịch sử biến động tồn theo khóa (created_at, id) tăng dần, bắt đầu sau mốc {@code (since, afterId)}. Bảng
     * stock_movements chỉ thêm, không sửa, nên report-service đọc lại một khoảng chồng lấn mỗi lượt và bỏ dòng trùng
     * theo id. supplier_id lấy từ serial (nếu có).
     */
    public List<MovementRow> movementsAfter(LocalDateTime since, long afterId, int limit) {
        return jdbc.query("""
                SELECT m.id, m.product_id, m.warehouse_id, m.stock_item_id, m.movement_type, m.ref_type, m.ref_id,
                       m.qty_change, m.unit_cost, si.supplier_id, m.user_id, m.created_at
                  FROM stock_movements m LEFT JOIN stock_items si ON si.id = m.stock_item_id
                 WHERE m.created_at > ? OR (m.created_at = ? AND m.id > ?)
                 ORDER BY m.created_at, m.id
                 LIMIT ?
                """, ReportSourceDao::movement, since, since, afterId, limit);
    }

    public record BalanceRow(Long id, Integer productId, Integer warehouseId, int qtyOnHand, int qtyHold,
            int qtyDamaged, int qtyInTransitIn, int qtyRentedLoaned, BigDecimal avgCost) {
    }

    /** Tồn hiện tại theo trang id tăng dần (job chụp tồn cuối ngày). */
    public List<BalanceRow> balancesAfter(long afterId, int limit) {
        return jdbc.query("""
                SELECT id, product_id, warehouse_id, qty_on_hand, qty_hold, qty_damaged, qty_in_transit_in,
                       qty_rented_loaned, avg_cost
                  FROM stock_balances
                 WHERE id > ?
                 ORDER BY id
                 LIMIT ?
                """, (rs, i) -> new BalanceRow(rs.getLong(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5),
                rs.getInt(6), rs.getInt(7), rs.getInt(8), rs.getBigDecimal(9)), afterId, limit);
    }

    // ------------------------------------------------------------------ API báo cáo (T45)

    public record WarehouseRow(Integer id, String code, String name, String type, String status, String color) {
    }

    public List<WarehouseRow> warehouses() {
        return jdbc.query("SELECT id, code, name, type, status, color FROM warehouses ORDER BY id",
                (rs, i) -> new WarehouseRow(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6)));
    }

    public record TransferReportRow(Integer id, String code, String status, Integer fromWarehouseId,
            Integer toWarehouseId, LocalDateTime createdAt, LocalDateTime shippedAt, LocalDate expectedDate,
            LocalDateTime receivedAt, BigDecimal totalValue) {
    }

    public record TransferItemRow(Integer transferId, Integer productId, String productCode, String productName,
            int qtySent, Integer qtyReceived) {
    }

    /**
     * Lịch sử phiếu chuyển (không tính nháp) lọc theo ngày tạo, kho đi / đến, trạng thái, sản phẩm. {@code scope}
     * null = mọi kho, ngược lại phiếu có kho đi hoặc kho đến thuộc scope. Mới nhất trước, tối đa {@code limit}.
     */
    public List<TransferReportRow> transferHistory(Collection<Integer> scope, LocalDate from, LocalDate to,
            Integer fromWarehouseId, Integer toWarehouseId, Collection<String> statuses, Integer productId,
            int limit) {
        if (scope != null && scope.isEmpty()) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder("""
                SELECT t.id, t.code, t.status, t.from_warehouse_id, t.to_warehouse_id, t.created_at, t.shipped_at,
                       t.expected_date, t.received_at, t.total_value
                  FROM stock_transfers t
                 WHERE t.status <> 'DRAFT'
                """);
        MapSqlParameterSource p = new MapSqlParameterSource();
        if (scope != null) {
            sql.append(" AND (t.from_warehouse_id IN (:scope) OR t.to_warehouse_id IN (:scope))");
            p.addValue("scope", scope);
        }
        if (from != null) {
            sql.append(" AND t.created_at >= :from");
            p.addValue("from", Timestamp.valueOf(from.atStartOfDay()));
        }
        if (to != null) {
            sql.append(" AND t.created_at < :to");
            p.addValue("to", Timestamp.valueOf(to.plusDays(1).atStartOfDay()));
        }
        if (fromWarehouseId != null) {
            sql.append(" AND t.from_warehouse_id = :fromWh");
            p.addValue("fromWh", fromWarehouseId);
        }
        if (toWarehouseId != null) {
            sql.append(" AND t.to_warehouse_id = :toWh");
            p.addValue("toWh", toWarehouseId);
        }
        if (statuses != null && !statuses.isEmpty()) {
            sql.append(" AND t.status IN (:statuses)");
            p.addValue("statuses", statuses);
        }
        if (productId != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM stock_transfer_items x WHERE x.transfer_id = t.id"
                    + " AND x.product_id = :productId)");
            p.addValue("productId", productId);
        }
        sql.append(" ORDER BY t.created_at DESC, t.id DESC LIMIT :limit");
        p.addValue("limit", limit);
        return named().query(sql.toString(), p, (rs, i) -> {
            java.sql.Date expected = rs.getDate(8);
            return new TransferReportRow(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getInt(5),
                    rs.getObject(6, LocalDateTime.class), rs.getObject(7, LocalDateTime.class),
                    expected == null ? null : expected.toLocalDate(), rs.getObject(9, LocalDateTime.class),
                    rs.getBigDecimal(10));
        });
    }

    public List<TransferItemRow> transferItems(Collection<Integer> transferIds) {
        if (transferIds.isEmpty()) {
            return List.of();
        }
        return named().query("""
                SELECT transfer_id, product_id, JSON_UNQUOTE(JSON_EXTRACT(product_snapshot, '$.code')),
                       JSON_UNQUOTE(JSON_EXTRACT(product_snapshot, '$.name')), qty_sent, qty_received
                  FROM stock_transfer_items
                 WHERE transfer_id IN (:ids)
                 ORDER BY transfer_id, id
                """, new MapSqlParameterSource("ids", transferIds), (rs, i) -> new TransferItemRow(rs.getInt(1),
                rs.getInt(2), rs.getString(3), rs.getString(4), rs.getInt(5), rs.getObject(6, Integer.class)));
    }

    /** Dashboard: phiếu đang chuyển đến (kho đến thuộc scope) và phiếu chờ duyệt (kho đi thuộc scope). */
    public record TransferCounts(int incomingTransfers, int incomingQty, int pendingApproval) {
    }

    public TransferCounts transferCounts(Collection<Integer> scope) {
        if (scope != null && scope.isEmpty()) {
            return new TransferCounts(0, 0, 0);
        }
        MapSqlParameterSource p = new MapSqlParameterSource();
        String inScope = "";
        String fromScope = "";
        if (scope != null) {
            p.addValue("scope", scope);
            inScope = " AND t.to_warehouse_id IN (:scope)";
            fromScope = " AND t.from_warehouse_id IN (:scope)";
        }
        Integer[] incoming = named().queryForObject("""
                SELECT COUNT(DISTINCT t.id), COALESCE(SUM(i.qty_sent), 0)
                  FROM stock_transfers t LEFT JOIN stock_transfer_items i ON i.transfer_id = t.id
                 WHERE t.status = 'IN_TRANSIT'""" + inScope, p,
                (rs, i) -> new Integer[] {rs.getInt(1), rs.getInt(2)});
        Integer pending = named().queryForObject(
                "SELECT COUNT(*) FROM stock_transfers t WHERE t.status = 'PENDING'" + fromScope, p, Integer.class);
        return new TransferCounts(incoming == null ? 0 : incoming[0], incoming == null ? 0 : incoming[1],
                pending == null ? 0 : pending);
    }

    private NamedParameterJdbcTemplate named() {
        return new NamedParameterJdbcTemplate(jdbc);
    }

    private static TransferRow transfer(ResultSet rs, int i) throws SQLException {
        java.sql.Date expected = rs.getDate(9);
        return new TransferRow(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getString(5),
                rs.getInt(6), rs.getString(7), rs.getObject(8, LocalDateTime.class),
                expected == null ? null : expected.toLocalDate(), rs.getObject(10, LocalDateTime.class));
    }

    private static MovementRow movement(ResultSet rs, int i) throws SQLException {
        long item = rs.getLong(4);
        Long stockItemId = rs.wasNull() ? null : item;
        int supplier = rs.getInt(10);
        Integer supplierId = rs.wasNull() ? null : supplier;
        return new MovementRow(rs.getLong(1), rs.getInt(2), rs.getInt(3), stockItemId, rs.getString(5),
                rs.getString(6), rs.getInt(7), rs.getInt(8), rs.getBigDecimal(9), supplierId, rs.getInt(11),
                rs.getObject(12, LocalDateTime.class));
    }
}
