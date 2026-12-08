package com.microinvent.report.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.report.client.ReportSourceClients;
import com.microinvent.report.report.Amounts;
import com.microinvent.report.report.NameLookup;
import com.microinvent.report.report.OperationsReportService;
import com.microinvent.report.report.ReportDao;
import com.microinvent.report.report.ReportPeriod;
import com.microinvent.report.report.SalesReportService;
import com.microinvent.report.report.StockReportService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ReportDocumentBuilderTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-30T03:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
    static final LocalDate D = LocalDate.of(2026, 11, 30);

    StockReportService stock = mock(StockReportService.class);
    SalesReportService sales = mock(SalesReportService.class);
    OperationsReportService ops = mock(OperationsReportService.class);
    NameLookup names = mock(NameLookup.class);
    ReportDocumentBuilder builder = new ReportDocumentBuilder(stock, sales, ops, names, CLOCK);

    @BeforeEach
    void user() {
        UserContextHolder.set(new UserContext(7L, "ql", Set.of("MANAGER"), Set.of(1L), false, null));
        when(names.warehouses()).thenReturn(Map.of(1, new ReportSourceClients.Warehouse(1, "HN01", "Kho HN",
                "MAIN", "ACTIVE", null)));
    }

    @AfterEach
    void clear() {
        UserContextHolder.clear();
    }

    @Test
    void inventoryGroupedByWarehouseDropsProductColumnsAndAddsTotals() {
        StockReportService.StockLine line = new StockReportService.StockLine(1, "HN01", "Kho HN", null, null, null,
                null, null, null, 2, 10, 1, 9, 0, 3, 0, new BigDecimal("500"));
        when(stock.inventory(isNull(), isNull(), isNull(), isNull(), eq("warehouse"), eq(true)))
                .thenReturn(new StockReportService.StockReport(D, D, StockReportService.Source.LIVE,
                        StockReportService.GroupBy.WAREHOUSE, line, List.of(line)));
        ExportParams p = new ExportParams(null, null, null, null, null, null, "warehouse", true, null, null, null,
                null, null, null, null, null, null, null, null);

        ReportDocument doc = builder.build(ReportExportType.INVENTORY, p);

        assertThat(doc.title()).isEqualTo("Báo cáo tồn kho");
        assertThat(doc.meta()).extracting(ReportDocument.Meta::value).contains("ql", "30/11/2026 10:00", "HN01",
                "Tồn hiện tại", "kho");
        ReportDocument.Table t = doc.tables().get(0);
        assertThat(t.columns()).extracting(ReportDocument.Column::header).startsWith("Mã kho", "Tên kho", "Số SP")
                .doesNotContain("Mã SP", "Tên SP");
        assertThat(t.rows().get(0)).containsExactly("HN01", "Kho HN", 2, 10L, 1L, 9L, 0L, 3L, 0L,
                new BigDecimal("500"));
        assertThat(doc.tables().get(1).name()).isEqualTo("Tổng cộng");
    }

    @Test
    void profitUsesExportLimitAndSourceLabels() {
        Amounts a = Amounts.of(3, new BigDecimal("300"), new BigDecimal("100"));
        when(sales.revenue(eq("month"), eq("product"), any(), any(), any(), anyInt(), anyBoolean()))
                .thenAnswer(inv -> {
                    assertThat((int) inv.getArgument(5)).isEqualTo(ReportDocumentBuilder.EXPORT_LIMIT_DEFAULT);
                    assertThat((boolean) inv.getArgument(6)).isTrue();
                    return new SalesReportService.RevenueReport(ReportPeriod.MONTH, ReportDao.SalesDim.PRODUCT, D,
                            D, a, Map.of("RENT", a), List.of(new SalesReportService.Bucket("2026-11", D, a)),
                            List.of(new SalesReportService.Group(5, "SP05", "Chuột", a, List.of())));
                });
        ExportParams p = new ExportParams(null, null, null, null, null, null, null, null, null, null, "month",
                "product", null, null, null, null, null, null, null);

        ReportDocument doc = builder.build(ReportExportType.PROFIT, p);

        assertThat(doc.tables()).extracting(ReportDocument.Table::name).containsExactly("Theo kỳ", "Theo nguồn",
                "Theo sản phẩm");
        assertThat(doc.tables().get(1).rows().get(0).get(0)).isEqualTo("Cho thuê");
        assertThat(doc.tables().get(2).rows().get(0)).containsExactly(5, "SP05", "Chuột", 3L, new BigDecimal("300"),
                new BigDecimal("100"), new BigDecimal("200"), new BigDecimal("66.67"));
    }

    @Test
    void truncatedRentalReportIsFlaggedInFile() {
        BigDecimal z = BigDecimal.ZERO;
        when(ops.rentals(any(), any(), any(), any(), any())).thenReturn(new OperationsReportService.RentalReport(D,
                D, new OperationsReportService.RentalSummary(0, 0, 0, 0, 0, z, z, z, z, z, z), List.of(), true));
        ReportDocument doc = builder.build(ReportExportType.RENTALS, ExportParams.EMPTY);
        assertThat(doc.meta()).anyMatch(m -> m.label().equals("Lưu ý") && m.value().contains("2000 hợp đồng"));
    }

    @Test
    void transfersListItemsWithDifference() {
        ReportSourceClients.Transfer tr = new ReportSourceClients.Transfer(4, "CK0004", "DISCREPANCY", 1, 2,
                LocalDateTime.of(2026, 11, 28, 8, 0), null, D, null, new BigDecimal("1000"));
        ReportSourceClients.TransferItem item = new ReportSourceClients.TransferItem(4, 5, "SP05", "Chuột", 10, 8);
        when(ops.transfers(any(), any(), any(), any(), any(), any(), any(), isNull())).thenReturn(
                new OperationsReportService.TransferReport(D, D, new OperationsReportService.TransferSummary(1, 0,
                        0, 1, Map.of("DISCREPANCY", 1), 10, 8), List.of(new OperationsReportService.TransferRow(tr,
                                "HN01", "HCM01", true, List.of(item)))));

        ReportDocument doc = builder.build(ReportExportType.TRANSFERS, ExportParams.EMPTY);

        assertThat(doc.tables().get(0).rows().get(0)).startsWith("CK0004", "DISCREPANCY", "HN01", "HCM01")
                .endsWith("Có");
        assertThat(doc.tables().get(1).rows().get(0)).containsExactly("CK0004", "SP05", "Chuột", 10, 8, -2);
    }
}
