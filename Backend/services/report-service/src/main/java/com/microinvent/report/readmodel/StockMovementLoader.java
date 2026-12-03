package com.microinvent.report.readmodel;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.client.InventoryFeedClient;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Nạp fact_stock_movements từ stock_movements của inventory-service (T36). stock_movements chỉ thêm không sửa nên
 * đọc theo khóa (created_at, id) tăng dần từ mốc đã lưu. Mỗi lượt có 2 bước:
 * <ol>
 * <li>Quét lại khoảng {@code overlap} trước mốc (giới hạn số trang) để nhặt dòng của transaction commit muộn –
 * dòng đã nạp bị bỏ qua nhờ khóa duy nhất source_movement_id. Bước này không bao giờ lùi mốc.</li>
 * <li>Đọc tiếp từ mốc, lưu mốc sau mỗi trang → lỗi giữa chừng không mất tiến độ, và nhiều dòng cùng một thời điểm
 * (nhập hàng loạt) không làm lượt sau đọc lại từ đầu mãi.</li>
 * </ol>
 * Dòng thiếu dữ liệu bắt buộc thì ghi log và bỏ qua (không chặn cả luồng); lỗi DB / mạng thì dừng lượt, lượt sau
 * đọc tiếp từ mốc đã lưu. NCC: theo serial, không có thì theo phiếu nhập (receipt_suppliers).
 */
@Service
public class StockMovementLoader {

    private static final Logger log = LoggerFactory.getLogger(StockMovementLoader.class);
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
        EtlCursorDao.Cursor saved = cursors.find(CURSOR).orElse(null);
        int inserted = 0;
        if (saved != null) {
            inserted += rescanOverlap(saved);
        }
        EtlCursorDao.Cursor cursor = saved != null ? saved : new EtlCursorDao.Cursor(START, 0);
        for (int page = 0; page < maxPages; page++) {
            List<InventoryFeedClient.Movement> rows = fetch(cursor.time(), cursor.id());
            if (rows.isEmpty()) {
                break;
            }
            inserted += insertAll(rows);
            InventoryFeedClient.Movement last = rows.get(rows.size() - 1);
            cursor = new EtlCursorDao.Cursor(last.createdAt(), last.id());
            cursors.save(CURSOR, cursor);
            if (rows.size() < pageSize) {
                break;
            }
        }
        return inserted;
    }

    /** Đọc lại (mốc − overlap, mốc]; dừng ở mốc, không đổi mốc. */
    private int rescanOverlap(EtlCursorDao.Cursor saved) {
        LocalDateTime since = saved.time().minus(overlap);
        long afterId = 0;
        int inserted = 0;
        for (int page = 0; page < maxPages; page++) {
            List<InventoryFeedClient.Movement> rows = fetch(since, afterId);
            List<InventoryFeedClient.Movement> inWindow = new ArrayList<>();
            boolean reachedCursor = false;
            for (InventoryFeedClient.Movement m : rows) {
                if (m.createdAt() == null || !before(m, saved)) {
                    reachedCursor = true;
                    break;
                }
                inWindow.add(m);
            }
            inserted += insertAll(inWindow);
            if (reachedCursor || rows.size() < pageSize) {
                break;
            }
            InventoryFeedClient.Movement last = rows.get(rows.size() - 1);
            since = last.createdAt();
            afterId = last.id();
        }
        return inserted;
    }

    private List<InventoryFeedClient.Movement> fetch(LocalDateTime since, long afterId) {
        ApiResponse<List<InventoryFeedClient.Movement>> res = inventory.movements(since.format(ISO), afterId,
                pageSize);
        return res == null || res.data() == null ? List.of() : res.data();
    }

    /** (createdAt, id) của m đứng trước hoặc bằng mốc c. */
    private static boolean before(InventoryFeedClient.Movement m, EtlCursorDao.Cursor c) {
        int cmp = m.createdAt().compareTo(c.time());
        return cmp < 0 || (cmp == 0 && m.id() <= c.id());
    }

    static boolean valid(InventoryFeedClient.Movement m) {
        return m.id() != null && m.productId() != null && m.warehouseId() != null && m.movementType() != null
                && m.createdAt() != null;
    }

    /** Ghi theo lô; dòng đã có (source_movement_id trùng) giữ nguyên. @return số dòng mới */
    int insertAll(List<InventoryFeedClient.Movement> rows) {
        List<Object[]> args = new ArrayList<>();
        for (InventoryFeedClient.Movement m : rows) {
            if (!valid(m)) {
                log.error("Bỏ qua biến động tồn thiếu dữ liệu bắt buộc: {}", m);
                continue;
            }
            BigDecimal unitCost = m.unitCost();
            BigDecimal value = unitCost == null ? BigDecimal.ZERO
                    : unitCost.multiply(BigDecimal.valueOf(Math.abs((long) m.qtyChange())))
                            .setScale(2, RoundingMode.HALF_UP);
            args.add(new Object[] {m.id(), Date.valueOf(m.createdAt().toLocalDate()), m.warehouseId(), m.productId(),
                    m.supplierId(), m.refType(), m.refId(), m.movementType(), m.refType(), m.refId(), m.qtyChange(),
                    unitCost, value});
        }
        if (args.isEmpty()) {
            return 0;
        }
        // Không dùng INSERT IGNORE: IGNORE biến lỗi dữ liệu (số tràn cột, NULL...) thành cảnh báo và ghi số sai.
        // ON DUPLICATE KEY không đổi gì → MySQL trả 1 cho dòng mới, 0 cho dòng đã có.
        int[] counts = jdbc.batchUpdate("""
                INSERT INTO fact_stock_movements (source_movement_id, movement_date, warehouse_id, product_id,
                       supplier_id, movement_type, ref_type, ref_id, qty, unit_cost, value)
                VALUES (?, ?, ?, ?,
                        COALESCE(?, (SELECT rs.supplier_id FROM receipt_suppliers rs
                                      WHERE ? = 'RECEIPT' AND rs.receipt_id = ?)),
                        ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE source_movement_id = source_movement_id
                """, args);
        int inserted = 0;
        for (int c : counts) {
            if (c == 1) {
                inserted++;
            }
        }
        return inserted;
    }
}
