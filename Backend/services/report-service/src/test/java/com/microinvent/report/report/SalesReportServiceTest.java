package com.microinvent.report.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.report.client.CatalogClient;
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

class SalesReportServiceTest {

    /** Hôm nay 29/11/2026 giờ VN. */
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-29T03:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));

    ReportDao dao = mock(ReportDao.class);
    NameLookup names = mock(NameLookup.class);
    SalesReportService service = new SalesReportService(dao, names, CLOCK);

    @BeforeEach
    void user() {
        UserContextHolder.set(new UserContext(1L, "kt", Set.of("ACCOUNTANT"), Set.of(1L, 2L), false, null));
    }

    @AfterEach
    void clear() {
        UserContextHolder.clear();
    }

    static ReportDao.DailyRow row(String day, Integer key, long qty, String revenue, String cost) {
        return new ReportDao.DailyRow(LocalDate.parse(day), key, qty, new BigDecimal(revenue), new BigDecimal(cost));
    }

    @Test
    void revenueByMonthAndProductWithProfitAndRefunds() {
        when(dao.salesDaily(any(), eq(LocalDate.of(2026, 10, 1)), eq(LocalDate.of(2026, 11, 29)), eq(List.of()),
                eq(ReportDao.SalesDim.PRODUCT))).thenReturn(List.of(
                        row("2026-10-05", 5, 2, "300000", "200000"),
                        row("2026-11-02", 5, 1, "150000", "100000"),
                        row("2026-11-03", 5, -1, "-150000", "-100000"),   // hàng trả lại
                        row("2026-11-10", 6, 4, "1000000", "400000")));
        when(dao.salesByType(any(), any(), any())).thenReturn(List.of(
                new ReportDao.SalesTypeRow("SALE", 7, new BigDecimal("1450000"), new BigDecimal("700000")),
                new ReportDao.SalesTypeRow("REFUND", -1, new BigDecimal("-150000"), new BigDecimal("-100000"))));
        when(names.products(anyCollection())).thenReturn(Map.of(5, new CatalogClient.Product(5, "SP05", "Chuột", 1),
                6, new CatalogClient.Product(6, "SP06", "Phím", 1)));

        SalesReportService.RevenueReport r = service.revenue("month", "product", LocalDate.of(2026, 10, 1), null,
                null, 100, false);

        assertThat(r.totals().revenue()).isEqualByComparingTo("1300000");
        assertThat(r.totals().profit()).isEqualByComparingTo("700000");
        assertThat(r.series()).extracting(SalesReportService.Bucket::bucket).containsExactly("2026-10", "2026-11");
        assertThat(r.series().get(1).amounts().revenue()).isEqualByComparingTo("1000000");
        assertThat(r.groups()).extracting(SalesReportService.Group::code).containsExactly("SP06", "SP05");
        assertThat(r.groups().get(1).amounts().qty()).isEqualTo(2);
        assertThat(r.groups().get(0).amounts().margin()).isEqualByComparingTo("60.00");
        assertThat(r.bySourceType()).containsKeys("SALE", "REFUND");
        // người dùng 2 kho, không lọc → phạm vi đúng 2 kho được gán
        verify(dao).salesDaily(eq(new ReportScope(Set.of(1, 2))), any(), any(), any(), any());
    }

    @Test
    void profitSortsByProfitAndCustomerNullIsRetail() {
        when(dao.salesDaily(any(), any(), any(), any(), eq(ReportDao.SalesDim.CUSTOMER))).thenReturn(List.of(
                row("2026-11-20", null, 1, "5000000", "4900000"),
                row("2026-11-21", 9, 1, "1000000", "200000")));
        when(names.customers(anyCollection())).thenReturn(Map.of(9, new NameLookup.Name("KH09", "Công ty A")));

        SalesReportService.RevenueReport r = service.revenue("day", "customer", null, null, null, 10, true);

        assertThat(r.from()).isEqualTo(LocalDate.of(2026, 10, 31));
        assertThat(r.groups()).extracting(SalesReportService.Group::name).containsExactly("Công ty A",
                SalesReportService.RETAIL);
    }

    @Test
    void importExportFillsEveryDayAndExcludesNothingButSale() {
        when(dao.importsDaily(any(), any(), any(), eq(ReportDao.ImportDim.SUPPLIER))).thenReturn(List.of(
                row("2026-11-28", 3, 10, "5000000", "0")));
        when(dao.salesDaily(any(), any(), any(), eq(List.of("SALE")), eq(ReportDao.SalesDim.CUSTOMER)))
                .thenReturn(List.of(row("2026-11-29", 9, 2, "700000", "400000")));
        when(names.suppliers(anyCollection())).thenReturn(Map.of(3, new NameLookup.Name("NCC03", "NCC Ba")));

        SalesReportService.ImportExportReport r = service.importExport(LocalDate.of(2026, 11, 27), null, null, null,
                null, 50);

        assertThat(r.daily()).hasSize(3);
        assertThat(r.daily().get(1).importQty()).isEqualTo(10);
        assertThat(r.daily().get(2).exportValue()).isEqualByComparingTo("700000");
        assertThat(r.imports().rows()).singleElement().satisfies(l -> assertThat(l.name()).isEqualTo("NCC Ba"));
        assertThat(r.exports().totalAmount()).isEqualByComparingTo("700000");
        assertThat(r.exports().by()).isEqualTo("CUSTOMER");
    }
}
