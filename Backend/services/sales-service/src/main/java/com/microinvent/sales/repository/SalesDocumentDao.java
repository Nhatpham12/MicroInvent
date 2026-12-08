package com.microinvent.sales.repository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Đọc / khóa phiếu xuất bằng JDBC cho phần thanh toán, công nợ, bảo hành (T34). Không dùng entity ExportSlip để
 * phần này không phụ thuộc cách phần phiếu xuất (T31) map bảng; chỉ ghi 2 cột paid_amount, payment_status.
 */
@Repository
public class SalesDocumentDao {

    private static final String SLIP_COLUMNS = """
            s.id, s.code, s.export_type, s.warehouse_id, s.customer_id, s.customer_snapshot, s.status, s.export_date,
            s.total_amount, s.deposit_amount, s.paid_amount, s.payment_status, s.due_date, s.created_at,
            s.returned_credit
            """;

    /** Tiền cọc đã trừ (ròng) của phiếu = trừ cọc (DEPOSIT_DEDUCT, IN) − trả lại vào cọc (DEPOSIT_DEDUCT, OUT). */
    private static final String DEPOSIT_USED = """
            (SELECT COALESCE(SUM(CASE WHEN p.direction = 'IN' THEN p.amount ELSE -p.amount END), 0) FROM payments p
             WHERE p.ref_type = 'EXPORT_SLIP' AND p.ref_id = s.id AND p.method = 'DEPOSIT_DEDUCT') AS deposit_used
            """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public SalesDocumentDao(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public record SlipRow(Integer id, String code, String exportType, Integer warehouseId, Integer customerId,
            JsonNode customer, String status, LocalDateTime exportDate, BigDecimal totalAmount,
            BigDecimal depositAmount, BigDecimal paidAmount, String paymentStatus, LocalDate dueDate,
            BigDecimal depositUsed, LocalDateTime createdAt, BigDecimal returnedCredit) {

        /** Phiếu chưa có đổi / trả. */
        public SlipRow(Integer id, String code, String exportType, Integer warehouseId, Integer customerId,
                JsonNode customer, String status, LocalDateTime exportDate, BigDecimal totalAmount,
                BigDecimal depositAmount, BigDecimal paidAmount, String paymentStatus, LocalDate dueDate,
                BigDecimal depositUsed, LocalDateTime createdAt) {
            this(id, code, exportType, warehouseId, customerId, customer, status, exportDate, totalAmount, depositAmount,
                    paidAmount, paymentStatus, dueDate, depositUsed, createdAt, BigDecimal.ZERO);
        }

        /** Còn phải thu = tổng − đã thu − giảm trừ do đổi / trả. */
        public BigDecimal outstanding() {
            return totalAmount.subtract(paidAmount).subtract(returnedCredit).max(BigDecimal.ZERO);
        }

        public BigDecimal depositRemaining() {
            return depositAmount.subtract(depositUsed).max(BigDecimal.ZERO);
        }

        /** Phần khách đã trả bằng tiền mặt / chuyển khoản (không tính phần trừ cọc) – hoàn tiền tối đa bằng số này. */
        public BigDecimal cashPaid() {
            return paidAmount.subtract(depositUsed.max(BigDecimal.ZERO)).max(BigDecimal.ZERO);
        }
    }

    /** Khóa dòng phiếu xuất tới hết transaction (2 lần ghi thanh toán cùng lúc chạy lần lượt). */
    public Optional<SlipRow> lockSlip(Integer id) {
        List<SlipRow> rows = jdbc.query("SELECT " + SLIP_COLUMNS + ", " + DEPOSIT_USED
                + " FROM export_slips s WHERE s.id = ? FOR UPDATE", this::slip, id);
        return rows.stream().findFirst();
    }

    public Optional<SlipRow> findSlip(Integer id) {
        return jdbc.query("SELECT " + SLIP_COLUMNS + ", " + DEPOSIT_USED + " FROM export_slips s WHERE s.id = ?",
                this::slip, id).stream().findFirst();
    }

    public void updateSlipPayment(Integer id, BigDecimal paidAmount, String paymentStatus) {
        jdbc.update("UPDATE export_slips SET paid_amount = ?, payment_status = ? WHERE id = ?", paidAmount,
                paymentStatus, id);
    }

    /**
     * Phiếu bán đã xuất còn nợ (tổng > đã thu + giảm trừ đổi / trả), lọc kho / khách; warehouseIds null = mọi kho. Gồm cả phiếu khách lẻ
     * không có customer_id (công nợ gộp vào nhóm "khách lẻ").
     */
    public List<SlipRow> unpaidSaleSlips(Collection<Integer> warehouseIds, Integer warehouseId, Integer customerId) {
        StringBuilder sql = new StringBuilder("SELECT " + SLIP_COLUMNS + ", " + DEPOSIT_USED + """
                 FROM export_slips s
                WHERE s.export_type = 'SALE' AND s.status = 'EXPORTED'
                  AND s.total_amount > s.paid_amount + s.returned_credit
                """);
        List<Object> args = new ArrayList<>();
        if (warehouseIds != null) {
            if (warehouseIds.isEmpty()) {
                return List.of();
            }
            sql.append(" AND s.warehouse_id IN (").append("?,".repeat(warehouseIds.size() - 1)).append("?)");
            args.addAll(warehouseIds);
        }
        if (warehouseId != null) {
            sql.append(" AND s.warehouse_id = ?");
            args.add(warehouseId);
        }
        if (customerId != null) {
            sql.append(" AND s.customer_id = ?");
            args.add(customerId);
        }
        sql.append(" ORDER BY s.export_date, s.id");
        return jdbc.query(sql.toString(), this::slip, args.toArray());
    }

    public record WarrantyRow(Integer slipId, String slipCode, Integer warehouseId, Integer customerId,
            JsonNode customer, LocalDateTime exportDate, Integer productId, JsonNode product, Integer qty,
            JsonNode serials, Integer warrantyMonths, LocalDate warrantyUntil) {
    }

    private static final String WARRANTY_SQL = """
            SELECT s.id AS slip_id, s.code, s.warehouse_id, s.customer_id, s.customer_snapshot, s.export_date,
                   i.product_id, i.product_snapshot, i.qty, i.serials, i.warranty_months, i.warranty_until
              FROM export_slip_items i JOIN export_slips s ON s.id = i.slip_id
             WHERE s.status = 'EXPORTED' AND s.export_type = 'SALE'
            """;

    /**
     * Dòng bán có serial này, không phân biệt hoa thường (mới nhất trước; serial có thể bán lại sau khi khách trả).
     * JSON_SEARCH coi %, _ là ký tự đại diện nên escape bằng '!'.
     */
    public List<WarrantyRow> soldLinesBySerial(String serial) {
        return jdbc.query(WARRANTY_SQL
                + " AND JSON_SEARCH(LOWER(CAST(i.serials AS CHAR)), 'one', LOWER(?), '!') IS NOT NULL"
                + " ORDER BY s.export_date DESC, s.id DESC LIMIT 20", this::warranty, likeEscape(serial));
    }

    static String likeEscape(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    /** Dòng bán theo mã sản phẩm lúc bán (snapshot), mới nhất trước. */
    public List<WarrantyRow> soldLinesByProductCode(String productCode, int limit) {
        return jdbc.query(WARRANTY_SQL
                + " AND LOWER(JSON_UNQUOTE(JSON_EXTRACT(i.product_snapshot, '$.code'))) = LOWER(?)"
                + " ORDER BY s.export_date DESC, s.id DESC LIMIT ?", this::warranty, productCode, limit);
    }

    private SlipRow slip(ResultSet rs, int i) throws SQLException {
        return new SlipRow(rs.getInt("id"), rs.getString("code"), rs.getString("export_type"),
                rs.getInt("warehouse_id"), rs.getObject("customer_id", Integer.class),
                json(rs.getString("customer_snapshot")), rs.getString("status"), rs.getObject("export_date", LocalDateTime.class),
                rs.getBigDecimal("total_amount"), rs.getBigDecimal("deposit_amount"), rs.getBigDecimal("paid_amount"),
                rs.getString("payment_status"), rs.getObject("due_date", LocalDate.class), rs.getBigDecimal("deposit_used"),
                rs.getObject("created_at", LocalDateTime.class), rs.getBigDecimal("returned_credit"));
    }

    private WarrantyRow warranty(ResultSet rs, int i) throws SQLException {
        return new WarrantyRow(rs.getInt("slip_id"), rs.getString("code"), rs.getInt("warehouse_id"),
                rs.getObject("customer_id", Integer.class), json(rs.getString("customer_snapshot")),
                rs.getObject("export_date", LocalDateTime.class), rs.getInt("product_id"),
                json(rs.getString("product_snapshot")), rs.getInt("qty"), json(rs.getString("serials")),
                rs.getObject("warranty_months", Integer.class), rs.getObject("warranty_until", LocalDate.class));
    }

    private JsonNode json(String raw) {
        if (raw == null || raw.isBlank()) {
            return mapper.nullNode();
        }
        try {
            return mapper.readTree(raw);
        } catch (Exception ex) {
            return mapper.nullNode();
        }
    }

    public record PendingSlipRow(Integer id, String code, Integer warehouseId, LocalDateTime createdAt) {
    }

    /** Phiếu xuất chờ xác nhận (PENDING) quá {@code hours} giờ kể từ lần sửa cuối – cảnh báo T35. */
    public List<PendingSlipRow> pendingSlips(int hours) {
        return jdbc.query("""
                SELECT id, code, warehouse_id, created_at FROM export_slips
                 WHERE status = 'PENDING' AND updated_at < NOW() - INTERVAL ? HOUR
                 ORDER BY id
                """, (rs, i) -> new PendingSlipRow(rs.getInt(1), rs.getString(2), rs.getInt(3),
                rs.getObject(4, LocalDateTime.class)), hours);
    }
}
