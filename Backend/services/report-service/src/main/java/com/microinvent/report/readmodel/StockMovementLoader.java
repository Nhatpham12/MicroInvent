package com.microinvent.report.readmodel;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.client.InventoryFeedClient;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Nạp fact_stock_movements từ stock_movements của inventory-service (T36). stock_movements chỉ thêm không sửa nên
 * đọc theo khóa (created_at, id) tăng dần từ mốc đã lưu. Transaction ghi tồn commit không theo thứ tự id/thời gian
 * nên mỗi lượt đọc lùi lại {@code overlap} trước mốc; dòng đã nạp bị bỏ qua nhờ khóa duy nhất source_movement_id.
 * NCC: lấy theo serial, không có thì theo phiếu nhập (receipt_suppliers – event receipt.confirmed).
 */
@Service
public class StockMovementLoader {

    static final String CURSOR = "stock-movements";
    static final LocalDateTime START = LocalDateTime.of(2000, 1, 1, 0, 0);
    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final InventoryFeedClient inventory;
    private final EtlCursorDao cursors;
    private final JdbcTemplate jdbc;
    private final Duration overlap;
    private final int pageSize;
    private final int maxPages;

    public StockMovementLoader(InventoryFeedClient inventory, EtlCursorDao cursors, JdbcTemplate jdbc,
            @Value("${microinvent.read-model.movement-overlap:10m}") Duration overlap,
            @Value("${microinvent.read-model.page-size:500}") int pageSize,
            @Value("${microinvent.read-model.max-pages:20}") int maxPages) {
        this.inventory = inventory;
        this.cursors = cursors;
        this.jdbc = jdbc;
        this.overlap = overlap;
        this.pageSize = pageSize;
        this.maxPages = maxPages;
    }

    /** @return số dòng mới nạp */
    public int loadForCurrentTenant() {
        EtlCursorDao.Cursor saved = cursors.find(CURSOR).orElse(new EtlCursorDao.Cursor(START, 0));
        LocalDateTime since = saved.time().minus(overlap);
        if (since.isBefore(START)) {
            since = START;
        }
        long afterId = 0;
        EtlCursorDao.Cursor last = saved;
        int inserted = 0;
        for (int page = 0; page < maxPages; page++) {
            ApiResponse<List<InventoryFeedClient.Movement>> res = inventory.movements(since.format(ISO), afterId,
                    pageSize);
            List<InventoryFeedClient.Movement> rows = res == null || res.data() == null ? List.of() : res.data();
            for (InventoryFeedClient.Movement m : rows) {
                inserted += insert(m);
                since = m.createdAt();
                afterId = m.id();
                if (isAfter(m, last)) {
                    last = new EtlCursorDao.Cursor(m.createdAt(), m.id());
                }
            }
            if (rows.size() < pageSize) {
                break;
            }
        }
        if (!last.equals(saved)) {
            cursors.save(CURSOR, last);
        }
        return inserted;
    }

    private static boolean isAfter(InventoryFeedClient.Movement m, EtlCursorDao.Cursor c) {
        int cmp = m.createdAt().compareTo(c.time());
        return cmp > 0 || (cmp == 0 && m.id() > c.id());
    }

    int insert(InventoryFeedClient.Movement m) {
        BigDecimal unitCost = m.unitCost();
        BigDecimal value = unitCost == null ? BigDecimal.ZERO
                : unitCost.multiply(BigDecimal.valueOf(Math.abs((long) m.qtyChange()))).setScale(2, RoundingMode.HALF_UP);
        return jdbc.update("""
                INSERT IGNORE INTO fact_stock_movements (source_movement_id, movement_date, warehouse_id, product_id,
                       supplier_id, movement_type, ref_type, ref_id, qty, unit_cost, value)
                VALUES (?, ?, ?, ?,
                        COALESCE(?, (SELECT rs.supplier_id FROM receipt_suppliers rs
                                      WHERE ? = 'RECEIPT' AND rs.receipt_id = ?)),
                        ?, ?, ?, ?, ?, ?)
                """, m.id(), Date.valueOf(m.createdAt().toLocalDate()), m.warehouseId(), m.productId(),
                m.supplierId(), m.refType(), m.refId(), m.movementType(), m.refType(), m.refId(), m.qtyChange(),
                unitCost, value);
    }
}
