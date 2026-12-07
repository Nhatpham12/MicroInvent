package com.microinvent.report.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.report.client.CatalogClient;
import com.microinvent.report.client.InventoryFeedClient;
import com.microinvent.report.client.ReportSourceClients;
import com.microinvent.report.readmodel.StockSnapshotService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class StockReportServiceTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-29T03:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
    static final LocalDate TODAY = LocalDate.of(2026, 11, 29);

    StockSnapshotService snapshots = mock(StockSnapshotService.class);
    ReportDao dao = mock(ReportDao.class);
    NameLookup names = mock(NameLookup.class);
    StockReportService service = new StockReportService(snapshots, dao, names, CLOCK);

    @BeforeEach
    void user() {
        UserContextHolder.set(new UserContext(1L, "ql", Set.of("MANAGER"), Set.of(1L), false, null));
        when(names.products(anyCollection())).thenReturn(Map.of(
                5, new CatalogClient.Product(5, "SP05", "Chuột", "cái", 1, "PK", "Phụ kiện"),
                6, new CatalogClient.Product(6, "SP06", "Phím", "cái", 1, "PK", "Phụ kiện")));
        when(names.warehouses()).thenReturn(Map.of(1, new ReportSourceClients.Warehouse(1, "HN01", "Kho Hà Nội",
                "MAIN", "ACTIVE", null)));
    }

    @AfterEach
    void clear() {
        UserContextHolder.clear();
    }

    @Test
    void todayReadsLiveBalancesFilteredByScopeWithSixColumns() {
        when(snapshots.currentBalances()).thenReturn(List.of(
                new InventoryFeedClient.Balance(1L, 5, 1, 10, 2, 1, 3, 4, new BigDecimal("1000")),
                new InventoryFeedClient.Balance(2L, 6, 1, 5, 0, 0, 0, 0, new BigDecimal("2000")),
                new InventoryFeedClient.Balance(3L, 5, 2, 99, 0, 0, 0, 0, new BigDecimal("1000"))));

        StockReportService.StockReport r = service.inventory(null, null, null, null, "detail", false);

        assertThat(r.source()).isEqualTo(StockReportService.Source.LIVE);
        assertThat(r.rows()).hasSize(2);
        StockReportService.StockLine l = r.rows().get(0);
        assertThat(List.of(l.onHand(), l.hold(), l.available(), l.rentedLoaned(), l.inTransitIn(), l.damaged()))
                .containsExactly(10L, 2L, 7L, 4L, 3L, 1L);
        assertThat(l.warehouseCode()).isEqualTo("HN01");
        assertThat(l.value()).isEqualByComparingTo("10000.00");
        assertThat(r.totals().onHand()).isEqualTo(15);
        assertThat(r.totals().productCount()).isEqualTo(2);

        StockReportService.StockReport byGroup = service.inventory(TODAY, null, null, null, "group", false);
        assertThat(byGroup.rows()).singleElement().satisfies(g -> {
            assertThat(g.groupName()).isEqualTo("Phụ kiện");
            assertThat(g.productId()).isNull();
            assertThat(g.productCount()).isEqualTo(2);
        });
    }

    @Test
    void pastDateUsesLatestSnapshotBeforeIt() {
        LocalDate asked = LocalDate.of(2026, 11, 20);
        when(dao.latestSnapshotDate(asked)).thenReturn(LocalDate.of(2026, 11, 19));
        when(dao.snapshot(LocalDate.of(2026, 11, 19), new ReportScope(Set.of(1)))).thenReturn(List.of(
                new ReportDao.SnapshotRow(1, 5, 4, 0, 0, 4, 0, 0, new BigDecimal("400"))));

        StockReportService.StockReport r = service.inventory(asked, null, 1, null, "product", false);

        assertThat(r.source()).isEqualTo(StockReportService.Source.SNAPSHOT);
        assertThat(r.dataDate()).isEqualTo(LocalDate.of(2026, 11, 19));
        assertThat(r.rows()).singleElement().satisfies(l -> assertThat(l.productCode()).isEqualTo("SP05"));
        verify(snapshots, never()).currentBalances();
    }

    @Test
    void inventoryDownIsServiceUnavailable() {
        when(snapshots.currentBalances()).thenThrow(new RuntimeException("down"));

        assertThatThrownBy(() -> service.inventory(null, null, null, null, null, false))
                .isInstanceOf(BusinessException.class).hasMessageContaining("tồn kho hiện tại");
        assertThatThrownBy(() -> service.inventory(null, null, null, null, "abc", false))
                .isInstanceOf(BusinessException.class);
    }
}
