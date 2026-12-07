package com.microinvent.report.readmodel;

import com.microinvent.common.event.DomainEvent;
import com.microinvent.common.event.EventTypes;
import com.microinvent.report.client.CatalogClient;
import com.microinvent.report.client.ProductLookup;
import com.microinvent.report.messaging.EventValues;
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
 * <li>{@code rental.returned} (rental-service, W7) → fact_sales RENT: tiền thuê ghi nhận khi khách trả hàng (theo
 * số lượng trả của lượt đó) + tiền phạt quá hạn, tính cho kho xuất của hợp đồng. Hàng mượn không có doanh thu.</li>
 * <li>{@code return.completed} (sales-service, W7) → fact_sales REFUND (âm: SL, giá trị, giá vốn của hàng trả theo
 * giá bán gốc) + RETURN_FEE (phí đổi trả theo bảng 3.8). Hàng đổi mới đi qua export.exported như phiếu bán thường.</li>
 * </ul>
 * Payload rental.returned / return.completed: xem Docs/api/report-events.md (hợp đồng với nghiệp vụ T41, T42).
 * Chống xử lý trùng: processed_events (eventId) trong cùng transaction, thêm khóa duy nhất theo dòng phiếu. Không
 * dùng INSERT IGNORE, số sai kiểu / tràn / có phần lẻ thì ném lỗi ({@link EventValues}) → event vào DLQ thay vì
 * ghi số sai. catalog lỗi lúc nhận event thì để trống nhóm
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
        if (!EventTypes.EXPORT_EXPORTED.equals(event.eventType()) && !EventTypes.RENTAL_RETURNED.equals(
                event.eventType()) && !EventTypes.RETURN_COMPLETED.equals(event.eventType())) {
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
        if (!EventValues.markProcessed(jdbc, event.eventId())) {
            return false;
        }
        Map<String, Object> p = event.payload() == null ? Map.of() : event.payload();
        switch (event.eventType()) {
            case EventTypes.EXPORT_EXPORTED -> writeSale(p, productInfo);
            case EventTypes.RECEIPT_CONFIRMED -> writeReceipt(p);
            case EventTypes.RENTAL_RETURNED -> writeRentalReturn(p, productInfo);
            case EventTypes.RETURN_COMPLETED -> writeSalesReturn(p, productInfo);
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
            if (productId == null || qty == null || qty <= 0) {
                throw new IllegalArgumentException("export.exported: dòng " + lineNo + " thiếu productId / qty > 0");
            }
            BigDecimal q = BigDecimal.valueOf(qty);
            BigDecimal revenue = nonNegative("return.completed", "unitPrice", money(line.get("unitPrice"))).multiply(q)
                    .setScale(2, RoundingMode.HALF_UP);
            BigDecimal cost = nonNegative("return.completed", "unitCost", money(line.get("unitCost"))).multiply(q)
                    .setScale(2, RoundingMode.HALF_UP);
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

    /**
     * Lượt trả hàng thuê: mỗi dòng 1 dòng RENT (SL trả, tiền thuê của dòng); phạt quá hạn thêm 1 dòng gắn sản phẩm
     * của dòng đầu (SL 0). Dòng 0 đồng bỏ qua (hàng mượn).
     */
    private void writeRentalReturn(Map<String, Object> p, Map<Integer, CatalogClient.Product> productInfo) {
        Integer returnId = required(p, "returnId");
        Integer warehouseId = required(p, "warehouseId");
        LocalDate day = requiredDate(p, "returnDate");
        Integer customerId = toInt(p.get("customerId"));
        Integer userId = toInt(p.get("salesUserId"));
        boolean loan = "LOAN".equals(p.get("rentalType"));
        List<Map<String, Object>> lines = lines(p);
        int lineNo = 0;
        Integer firstProduct = null;
        for (Map<String, Object> line : lines) {
            lineNo++;
            Integer productId = toInt(line.get("productId"));
            Integer qty = toInt(line.get("qty"));
            if (productId == null || qty == null) {
                throw new IllegalArgumentException("rental.returned: dòng " + lineNo + " thiếu productId / qty");
            }
            positiveQty("rental.returned", lineNo, qty);
            firstProduct = firstProduct == null ? productId : firstProduct;
            BigDecimal rent = loan ? BigDecimal.ZERO : nonNegative("rental.returned", "rentAmount",
                    money(line.get("rentAmount")));
            if (rent.signum() != 0) {
                insertFact(day, warehouseId, productId, productInfo, customerId, userId, "RENT", returnId, lineNo,
                        qty, rent, BigDecimal.ZERO);
            }
        }
        BigDecimal penalty = nonNegative("rental.returned", "penaltyAmount", money(p.get("penaltyAmount")));
        if (penalty.signum() != 0) {
            if (firstProduct == null) {
                throw new IllegalArgumentException("rental.returned có tiền phạt nhưng không có dòng hàng");
            }
            insertFact(day, warehouseId, firstProduct, productInfo, customerId, userId, "RENT", returnId,
                    lines.size() + 1, 0, penalty, BigDecimal.ZERO);
        }
    }

    /**
     * Phiếu đổi / trả hoàn tất: hàng trả ghi âm (REFUND) theo đơn giá / giá vốn của phiếu bán gốc, tính cho kho của
     * phiếu bán gốc (warehouseId; thiếu thì kho nhận trả) để doanh thu thuần của kho bán đúng; phí đổi trả ghi dương
     * (RETURN_FEE) gắn sản phẩm của dòng đầu.
     */
    private void writeSalesReturn(Map<String, Object> p, Map<Integer, CatalogClient.Product> productInfo) {
        Integer returnId = required(p, "returnId");
        Integer warehouseId = toInt(p.get("warehouseId"));
        if (warehouseId == null) {
            warehouseId = required(p, "returnWarehouseId");
        }
        LocalDate day = requiredDate(p, "returnDate");
        Integer customerId = toInt(p.get("customerId"));
        Integer userId = toInt(p.get("salesUserId"));
        List<Map<String, Object>> lines = lines(p);
        int lineNo = 0;
        Integer firstProduct = null;
        for (Map<String, Object> line : lines) {
            lineNo++;
            Integer productId = toInt(line.get("productId"));
            Integer qty = toInt(line.get("qty"));
            if (productId == null || qty == null) {
                throw new IllegalArgumentException("return.completed: dòng " + lineNo + " thiếu productId / qty");
            }
            positiveQty("return.completed", lineNo, qty);
            firstProduct = firstProduct == null ? productId : firstProduct;
            BigDecimal q = BigDecimal.valueOf(qty);
            BigDecimal revenue = nonNegative("return.completed", "unitPrice", money(line.get("unitPrice"))).multiply(q)
                    .setScale(2, RoundingMode.HALF_UP);
            BigDecimal cost = nonNegative("return.completed", "unitCost", money(line.get("unitCost"))).multiply(q)
                    .setScale(2, RoundingMode.HALF_UP);
            insertFact(day, warehouseId, productId, productInfo, customerId, userId, "REFUND", returnId, lineNo, -qty,
                    revenue.negate(), cost.negate());
        }
        BigDecimal fee = nonNegative("return.completed", "feeAmount", money(p.get("feeAmount")));
        if (fee.signum() != 0) {
            if (firstProduct == null) {
                throw new IllegalArgumentException("return.completed có phí nhưng không có dòng hàng");
            }
            insertFact(day, warehouseId, firstProduct, productInfo, customerId, userId, "RETURN_FEE", returnId, 1, 0,
                    fee, BigDecimal.ZERO);
        }
    }

    private void insertFact(LocalDate day, Integer warehouseId, Integer productId,
            Map<Integer, CatalogClient.Product> productInfo, Integer customerId, Integer userId, String sourceType,
            Integer sourceId, int lineNo, int qty, BigDecimal revenue, BigDecimal cost) {
        CatalogClient.Product info = productInfo.get(productId);
        jdbc.update("""
                INSERT INTO fact_sales (sale_date, warehouse_id, product_id, product_group_id, customer_id,
                       sales_user_id, source_type, source_id, line_no, qty, revenue, cost)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE source_id = source_id
                """, Date.valueOf(day), warehouseId, productId, info == null ? null : info.groupId(), customerId,
                userId, sourceType, sourceId, lineNo, qty, revenue, cost);
    }

    /** Số lượng phải dương; sai thì ném lỗi → DLQ, không ghi số sai vào read model. */
    private static void positiveQty(String event, int lineNo, int qty) {
        if (qty <= 0) {
            throw new IllegalArgumentException(event + ": dòng " + lineNo + " qty phải > 0 (nhận " + qty + ")");
        }
    }

    /** Tiền không được âm (dấu do source_type quyết định); trả về đã làm tròn 2 số lẻ. */
    private static BigDecimal nonNegative(String event, String field, BigDecimal v) {
        if (v.signum() < 0) {
            throw new IllegalArgumentException(event + ": " + field + " không được âm (nhận " + v + ")");
        }
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static LocalDate requiredDate(Map<String, Object> p, String key) {
        LocalDate d = date(p.get(key));
        if (d == null) {
            throw new IllegalArgumentException("Event thiếu " + key);
        }
        return d;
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
        return EventValues.money(v);
    }

    static Integer toInt(Object v) {
        return EventValues.toInt(v);
    }
}
