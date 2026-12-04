package com.microinvent.report.readmodel;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.client.InventoryFeedClient;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Chụp tồn cuối ngày vào stock_snapshots (T36, xem tồn theo thời điểm – SRS 3.7.1). Đọc hết tồn hiện tại theo
 * trang rồi thay toàn bộ ảnh chụp của ngày trong 1 transaction: chạy lại trong ngày thì ghi đè, không nhân đôi.
 */
@Service
public class StockSnapshotService {

    private final InventoryFeedClient inventory;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final int pageSize;

    public StockSnapshotService(InventoryFeedClient inventory, JdbcTemplate jdbc, TransactionTemplate tx,
            @Value("${microinvent.read-model.page-size:500}") int pageSize) {
        this.inventory = inventory;
        this.jdbc = jdbc;
        this.tx = tx;
        this.pageSize = pageSize;
    }

    /** @return số dòng ảnh chụp của ngày */
    public int snapshot(LocalDate day) {
        List<InventoryFeedClient.Balance> all = currentBalances();
        Date date = Date.valueOf(day);
        tx.executeWithoutResult(s -> {
            jdbc.update("DELETE FROM stock_snapshots WHERE snapshot_date = ?", date);
            jdbc.batchUpdate("""
                    INSERT INTO stock_snapshots (snapshot_date, warehouse_id, product_id, qty_on_hand, qty_hold,
                           qty_damaged, qty_available, qty_in_transit, qty_rented_loaned, stock_value)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, all, 500, (ps, b) -> {
                ps.setDate(1, date);
                ps.setInt(2, b.warehouseId());
                ps.setInt(3, b.productId());
                ps.setInt(4, b.qtyOnHand());
                ps.setInt(5, b.qtyHold());
                ps.setInt(6, b.qtyDamaged());
                ps.setInt(7, available(b));
                ps.setInt(8, b.qtyInTransitIn());
                ps.setInt(9, b.qtyRentedLoaned());
                ps.setBigDecimal(10, value(b));
            });
        });
        return all.size();
    }

    /** Toàn bộ tồn hiện tại (mọi kho) đọc theo trang từ inventory-service – cũng dùng cho báo cáo tồn "hôm nay". */
    public List<InventoryFeedClient.Balance> currentBalances() {
        List<InventoryFeedClient.Balance> all = new ArrayList<>();
        long afterId = 0;
        while (true) {
            ApiResponse<List<InventoryFeedClient.Balance>> res = inventory.balances(afterId, pageSize);
            List<InventoryFeedClient.Balance> rows = res == null || res.data() == null ? List.of() : res.data();
            all.addAll(rows);
            if (rows.size() < pageSize) {
                break;
            }
            afterId = rows.get(rows.size() - 1).id();
        }
        return all;
    }

    public static int available(InventoryFeedClient.Balance b) {
        return Math.max(0, b.qtyOnHand() - b.qtyHold() - b.qtyDamaged());
    }

    public static BigDecimal value(InventoryFeedClient.Balance b) {
        BigDecimal cost = b.avgCost() == null ? BigDecimal.ZERO : b.avgCost();
        return cost.multiply(BigDecimal.valueOf(b.qtyOnHand())).setScale(2, RoundingMode.HALF_UP);
    }
}
