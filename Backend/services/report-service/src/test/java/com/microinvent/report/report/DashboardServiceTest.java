package com.microinvent.report.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class DashboardServiceTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-29T03:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
    static final LocalDate TODAY = LocalDate.of(2026, 11, 29);

    StockReportService stock = mock(StockReportService.class);
    SalesReportService sales = mock(SalesReportService.class);
    com.microinvent.report.client.ReportSourceClients.Inventory inventory = mock(
            com.microinvent.report.client.ReportSourceClients.Inventory.class);
    ReportDao dao = mock(ReportDao.class);
    DashboardService service = new DashboardService(stock, sales, inventory, dao, CLOCK);

    @AfterEach
    void clear() {
        UserContextHolder.clear();
    }

    @Test
    void cardsAreFilledAndInventoryOutageIsReported() {
        UserContextHolder.set(new UserContext(2L, "tk", Set.of("STOREKEEPER"), Set.of(1L), false, 1L));
        when(stock.balances(eq(TODAY), any())).thenThrow(new BusinessException(ErrorCode.SERVICE_UNAVAILABLE));
        when(dao.salesDaily(any(), eq(TODAY), eq(TODAY), eq(List.of()), eq(ReportDao.SalesDim.WAREHOUSE)))
                .thenReturn(List.of(new ReportDao.DailyRow(TODAY, 1, 2, new BigDecimal("500"), new BigDecimal("300"))));
        when(sales.importExport(eq(TODAY.minusDays(6)), eq(TODAY), any(), eq("total"), eq("total"), anyInt()))
                .thenReturn(new SalesReportService.ImportExportReport(TODAY.minusDays(6), TODAY, null, null,
                        List.of(new SalesReportService.DailyFlow(TODAY, 1, BigDecimal.ONE, 2, BigDecimal.TEN))));
        when(inventory.transferCounts(List.of(1))).thenThrow(new RuntimeException("down"));
        when(dao.activeAlerts(any())).thenReturn(List.of(new ReportDao.AlertCount("LOW_STOCK", 3),
                new ReportDao.AlertCount("RENT_OVERDUE", 1)));

        DashboardService.Dashboard d = service.dashboard(null, 7);

        assertThat(d.warehouseIds()).containsExactly(1);
        assertThat(d.stock()).isNull();
        assertThat(d.transfers()).isNull();
        assertThat(d.unavailable()).containsExactly("inventory-service");
        assertThat(d.revenueToday().total().revenue()).isEqualByComparingTo("500");
        assertThat(d.revenueToday().byWarehouse()).containsKey(1);
        assertThat(d.importExport()).hasSize(1);
        assertThat(d.alerts().total()).isEqualTo(4);
    }

    @Test
    void stockCardSums() {
        DashboardService.StockCard c = DashboardService.stockCard(List.of(
                new ReportDao.SnapshotRow(1, 5, 10, 2, 1, 7, 3, 4, new BigDecimal("100")),
                new ReportDao.SnapshotRow(2, 5, 0, 0, 0, 0, 1, 0, BigDecimal.ZERO)));
        assertThat(c.productCount()).isEqualTo(1);
        assertThat(c.onHand()).isEqualTo(10);
        assertThat(c.inTransitIn()).isEqualTo(4);
        assertThat(c.value()).isEqualByComparingTo("100");
    }
}
