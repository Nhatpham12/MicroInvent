package com.microinvent.report.report;

import com.microinvent.common.exception.BusinessException;
import com.microinvent.report.client.ReportSourceClients;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Dashboard (API #70, SRS 7.1.3) theo kho đang chọn hoặc toàn bộ phạm vi người xem: tổng tồn, doanh thu hôm nay,
 * biểu đồ nhập / xuất {@code days} ngày, hàng đang chuyển đến, phiếu chuyển chờ duyệt, cảnh báo đang hiệu lực. Mỗi
 * thẻ lấy từ một nguồn; nguồn lỗi thì thẻ đó null và tên nguồn nằm trong {@code unavailable} (dashboard không trắng
 * trang vì một service).
 */
@Service
public class DashboardService {

    public record StockCard(long productCount, long onHand, long available, long hold, long inTransitIn,
            long rentedLoaned, long damaged, BigDecimal value) {
    }

    public record RevenueCard(LocalDate date, Amounts total, Map<Integer, BigDecimal> byWarehouse) {
    }

    public record AlertCard(int total, Map<String, Integer> byType) {
    }

    public record Dashboard(List<Integer> warehouseIds, StockCard stock, RevenueCard revenueToday,
            List<SalesReportService.DailyFlow> importExport, ReportSourceClients.TransferCounts transfers,
            AlertCard alerts, List<String> unavailable) {
    }

    private final StockReportService stock;
    private final SalesReportService sales;
    private final ReportSourceClients.Inventory inventory;
    private final ReportDao dao;
    private final Clock clock;

    public DashboardService(StockReportService stock, SalesReportService sales,
            ReportSourceClients.Inventory inventory, ReportDao dao, Clock clock) {
        this.stock = stock;
        this.sales = sales;
        this.inventory = inventory;
        this.dao = dao;
        this.clock = clock;
    }

    public Dashboard dashboard(List<Integer> warehouseIds, int days) {
        ReportScope scope = ReportScope.of(warehouseIds);
        LocalDate today = LocalDate.now(clock);
        List<String> unavailable = new ArrayList<>();

        StockCard stockCard = null;
        try {
            stockCard = stockCard(stock.balances(today, scope).rows());
        } catch (BusinessException ex) {
            unavailable.add("inventory-service");
        }

        Map<Integer, BigDecimal> byWh = new LinkedHashMap<>();
        Amounts total = Amounts.ZERO;
        for (ReportDao.DailyRow r : dao.salesDaily(scope, today, today, List.of(), ReportDao.SalesDim.WAREHOUSE)) {
            byWh.merge(r.key(), r.amount(), BigDecimal::add);
            total = total.plus(r.qty(), r.amount(), r.cost());
        }
        RevenueCard revenue = new RevenueCard(today, total, byWh);

        List<SalesReportService.DailyFlow> flow = sales.importExport(today.minusDays(days - 1L), today,
                warehouseIds, "total", "total", 1).daily();

        ReportSourceClients.TransferCounts transfers = scope.isEmpty()
                ? new ReportSourceClients.TransferCounts(0, 0, 0)
                : OperationsReportService.optional("inventory-service", unavailable,
                        () -> inventory.transferCounts(scope.list()));
        if (transfers == null && !unavailable.contains("inventory-service")) {
            unavailable.add("inventory-service");
        }

        Map<String, Integer> byType = new LinkedHashMap<>();
        int alertTotal = 0;
        for (ReportDao.AlertCount a : dao.activeAlerts(scope)) {
            byType.put(a.type(), a.count());
            alertTotal += a.count();
        }
        return new Dashboard(scope.list(), stockCard, revenue, flow, transfers, new AlertCard(alertTotal, byType),
                unavailable.stream().distinct().toList());
    }

    static StockCard stockCard(List<ReportDao.SnapshotRow> rows) {
        long onHand = 0;
        long available = 0;
        long hold = 0;
        long transit = 0;
        long rented = 0;
        long damaged = 0;
        BigDecimal value = BigDecimal.ZERO;
        for (ReportDao.SnapshotRow r : rows) {
            onHand += r.qtyOnHand();
            available += r.qtyAvailable();
            hold += r.qtyHold();
            transit += r.qtyInTransit();
            rented += r.qtyRentedLoaned();
            damaged += r.qtyDamaged();
            value = value.add(r.stockValue());
        }
        return new StockCard(StockReportService.distinctInStock(rows), onHand, available, hold, transit, rented,
                damaged, value);
    }
}
