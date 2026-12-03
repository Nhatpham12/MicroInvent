package com.microinvent.report.readmodel;

import com.microinvent.common.event.DomainEvent;
import com.microinvent.common.event.EventTypes;
import com.microinvent.report.client.CatalogClient;
import com.microinvent.report.client.ProductLookup;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ghi read model từ event (T36):
 * <ul>
 * <li>{@code export.exported} (sales-service) → fact_sales, mỗi dòng phiếu 1 dòng: doanh thu = SL × đơn giá (chưa
 * VAT), giá vốn = SL × giá vốn lúc xuất. Chỉ phiếu SALE (xuất hỏng / bảo hành / trả NCC không phải doanh thu).</li>
 * <li>{@code receipt.confirmed} (procurement-service) → receipt_suppliers và điền NCC vào fact_stock_movements của
 * phiếu nhập đó.</li>
 * </ul>
 * Chống xử lý trùng: processed_events (eventId) trong cùng transaction, thêm khóa duy nhất theo dòng phiếu (không
 * dùng INSERT IGNORE để lỗi dữ liệu vẫn báo ra thay vì ghi số sai). catalog lỗi lúc nhận event thì để trống nhóm
 * sản phẩm, {@link #backfillProductGroups()} điền lại sau.
 */
@Service
public class ReadModelEventWriter {

    private final JdbcTemplate jdbc;
    private final ProductLookup products;

    public ReadModelEventWriter(JdbcTemplate jdbc, ProductLookup products) {
        this.jdbc = jdbc;
        this.products = products;
    }

    /** Nhóm sản phẩm tra trước, ngoài transaction (catalog lỗi thì để trống nhóm, không làm hỏng việc nạp). */
    public Map<Integer, CatalogClient.Product> lookupProducts(DomainEvent event) {
        if (!EventTypes.EXPORT_EXPORTED.equals(event.eventType())) {
            return Map.of();
        }
        List<Integer> ids = new ArrayList<>();
        for (Map<String, Object> line : lines(event.payload())) {
            Integer id = toInt(line.get("productId"));
            if (id != null) {
                ids.add(id);
            }
        }
        return ids.isEmpty() ? Map.of() : products.find(ids);
    }

    /** @return false nếu event đã xử lý trước đó */
    @Transactional
    public boolean write(DomainEvent event, Map<Integer, CatalogClient.Product> productInfo) {
        if (jdbc.update("INSERT IGNORE INTO processed_events (event_id) VALUES (?)", event.eventId()) == 0) {
            return false;
        }
        Map<String, Object> p = event.payload() == null ? Map.of() : event.payload();
        switch (event.eventType()) {
            case EventTypes.EXPORT_EXPORTED -> writeSale(p, productInfo);
            case EventTypes.RECEIPT_CONFIRMED -> writeReceipt(p);
            default -> throw new IllegalArgumentException("Không xử lý event " + event.eventType());
        }
        return true;
    }

    private void writeSale(Map<String, Object> p, Map<Integer, CatalogClient.Product> productInfo) {
        if (!"SALE".equals(p.get("exportType"))) {
            return;
        }
        Integer slipId = required(p, "slipId");
        Integer warehouseId = required(p, "warehouseId");
        LocalDate day = date(p.get("exportDate"));
        if (day == null) {
            throw new IllegalArgumentException("export.exported thiếu exportDate");
        }
        int lineNo = 0;
        for (Map<String, Object> line : lines(p)) {
            lineNo++;
            Integer productId = toInt(line.get("productId"));
            Integer qty = toInt(line.get("qty"));
            if (productId == null || qty == null) {
                throw new IllegalArgumentException("export.exported: dòng " + lineNo + " thiếu productId / qty");
            }
            BigDecimal q = BigDecimal.valueOf(qty);
            BigDecimal revenue = money(line.get("unitPrice")).multiply(q).setScale(2, RoundingMode.HALF_UP);
            BigDecimal cost = money(line.get("unitCost")).multiply(q).setScale(2, RoundingMode.HALF_UP);
            CatalogClient.Product info = productInfo.get(productId);
            jdbc.update("""
                    INSERT INTO fact_sales (sale_date, warehouse_id, product_id, product_group_id, customer_id,
                           sales_user_id, source_type, source_id, line_no, qty, revenue, cost)
                    VALUES (?, ?, ?, ?, ?, ?, 'SALE', ?, ?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE source_id = source_id
                    """, Date.valueOf(day), warehouseId, productId, info == null ? null : info.groupId(),
                    toInt(p.get("customerId")), toInt(p.get("salesUserId")), slipId, lineNo, qty, revenue, cost);
        }
    }

    private void writeReceipt(Map<String, Object> p) {
        Integer receiptId = required(p, "receiptId");
        Integer supplierId = toInt(p.get("supplierId"));
        LocalDate day = date(p.get("receiptDate"));
        jdbc.update("""
                INSERT INTO receipt_suppliers (receipt_id, supplier_id, warehouse_id, receipt_date) VALUES (?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE supplier_id = VALUES(supplier_id), warehouse_id = VALUES(warehouse_id),
                                        receipt_date = VALUES(receipt_date)
                """, receiptId, supplierId, required(p, "warehouseId"), day == null ? null : Date.valueOf(day));
        if (supplierId != null) {
            jdbc.update("""
                    UPDATE fact_stock_movements SET supplier_id = ?
                     WHERE ref_type = 'RECEIPT' AND ref_id = ? AND supplier_id IS NULL
                    """, supplierId, receiptId);
        }
    }

    /**
     * Điền product_group_id còn trống của fact_sales (catalog lỗi lúc nhận event). Chạy định kỳ cùng job read model.
     * @return số dòng đã điền
     */
    public int backfillProductGroups() {
        List<Integer> ids = jdbc.queryForList(
                "SELECT DISTINCT product_id FROM fact_sales WHERE product_group_id IS NULL LIMIT "
                        + CatalogClient.MAX_IDS, Integer.class);
        if (ids.isEmpty()) {
            return 0;
        }
        int updated = 0;
        for (CatalogClient.Product p : products.find(ids).values()) {
            if (p.groupId() != null) {
                updated += jdbc.update("UPDATE fact_sales SET product_group_id = ? "
                        + "WHERE product_id = ? AND product_group_id IS NULL", p.groupId(), p.id());
            }
        }
        return updated;
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> lines(Map<String, Object> p) {
        Object raw = p == null ? null : p.get("lines");
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException("lines không phải danh sách");
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) {
                throw new IllegalArgumentException("Dòng phiếu không hợp lệ");
            }
            out.add((Map<String, Object>) m);
        }
        return out;
    }

    private static Integer required(Map<String, Object> p, String key) {
        Integer v = toInt(p.get(key));
        if (v == null) {
            throw new IllegalArgumentException("Event thiếu " + key);
        }
        return v;
    }

    /** "2026-11-29T10:15:00" hoặc "2026-11-29" → ngày. */
    static LocalDate date(Object v) {
        if (v == null) {
            return null;
        }
        String s = v.toString().trim();
        try {
            return s.length() > 10 ? LocalDateTime.parse(s).toLocalDate() : LocalDate.parse(s);
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Ngày không hợp lệ: " + s, ex);
        }
    }

    static BigDecimal money(Object v) {
        if (v == null) {
            return BigDecimal.ZERO;
        }
        if (v instanceof BigDecimal b) {
            return b;
        }
        try {
            return new BigDecimal(v.toString().trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Số tiền không hợp lệ: " + v, ex);
        }
    }

    static Integer toInt(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.valueOf(v.toString().trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
