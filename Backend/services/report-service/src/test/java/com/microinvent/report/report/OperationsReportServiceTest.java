package com.microinvent.report.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.client.ReportSourceClients;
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

class OperationsReportServiceTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-29T03:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));

    ReportSourceClients.Rental rental = mock(ReportSourceClients.Rental.class);
    ReportSourceClients.Sales sales = mock(ReportSourceClients.Sales.class);
    ReportSourceClients.Inventory inventory = mock(ReportSourceClients.Inventory.class);
    StockReportService stock = mock(StockReportService.class);
    ReportDao dao = mock(ReportDao.class);
    NameLookup names = mock(NameLookup.class);
    OperationsReportService service = new OperationsReportService(rental, sales, inventory, stock, dao, names,
            CLOCK);

    @BeforeEach
    void user() {
        UserContextHolder.set(new UserContext(1L, "admin", Set.of("ADMIN"), Set.of(), true, null));
        when(names.warehouses()).thenReturn(Map.of(
                1, new ReportSourceClients.Warehouse(1, "HN01", "Hà Nội", "MAIN", "ACTIVE", null),
                2, new ReportSourceClients.Warehouse(2, "HCM01", "HCM", "BRANCH", "ACTIVE", null)));
    }

    @AfterEach
    void clear() {
        UserContextHolder.clear();
    }

    static ReportSourceClients.RentalContract contract(int id, String state, LocalDate start, int qty, int returned,
            String deposit, String outstanding) {
        return new ReportSourceClients.RentalContract(id, "PCT-" + id, "RENT", 1, 5, "An", start,
                start.plusDays(7), "ACTIVE", state, 0, new BigDecimal(deposit), new BigDecimal("300000"),
                BigDecimal.ZERO, new BigDecimal("100000"), new BigDecimal(outstanding), "PARTIAL",
                List.of(new ReportSourceClients.RentalItem(7, "M1", "Máy", qty, returned, new BigDecimal("1000"))));
    }

    @Test
    void rentalsKeepOpenContractsAndCountStates() {
        when(rental.report(isNull(), isNull(), isNull(), eq(false), isNull(), eq("2026-11-29"), eq("2026-10-01"),
                anyInt()))
                .thenReturn(ApiResponse.ok(List.of(
                        contract(1, "OVERDUE", LocalDate.of(2026, 9, 1), 3, 1, "500000", "200000"),
                        contract(2, "RETURNED", LocalDate.of(2026, 9, 2), 2, 2, "0", "0"),     // ngoài khoảng
                        contract(3, "NOT_RETURNED", LocalDate.of(2026, 11, 20), 1, 0, "100000", "200000"))));
        when(dao.salesByType(any(), any(), any())).thenReturn(List.of(
                new ReportDao.SalesTypeRow("RENT", 2, new BigDecimal("450000"), BigDecimal.ZERO),
                new ReportDao.SalesTypeRow("SALE", 1, new BigDecimal("999"), BigDecimal.ZERO)));

        OperationsReportService.RentalReport r = service.rentals(null, null, null, null, null);

        assertThat(r.from()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(r.contracts()).extracting(c -> c.contract().id()).containsExactly(1, 3);
        assertThat(r.contracts().get(0).warehouseCode()).isEqualTo("HN01");
        OperationsReportService.RentalSummary s = r.summary();
        assertThat(List.of(s.contracts(), s.overdue(), s.notReturned(), s.returned())).containsExactly(2, 1, 1, 0);
        assertThat(s.outstandingQty()).isEqualTo(3);
        assertThat(s.depositHeld()).isEqualByComparingTo("600000");
        assertThat(s.rentRevenue()).isEqualByComparingTo("450000");
        assertThat(r.truncated()).isFalse();
    }

    @Test
    void debtsCombineSalesAndRentalAndSurviveRentalOutage() {
        ReportSourceClients.ReceivableSummary receivable = new ReportSourceClients.ReceivableSummary(30, 2, 3,
                new BigDecimal("1000"), BigDecimal.ZERO, new BigDecimal("1000"), new BigDecimal("100"),
                new BigDecimal("900"), new BigDecimal("400"), 1, 1, List.of(), List.of());
        when(sales.receivableSummary(isNull(), isNull(), eq(20))).thenReturn(ApiResponse.ok(receivable));
        when(rental.report(isNull(), isNull(), isNull(), eq(true), isNull(), isNull(), isNull(), anyInt())).thenReturn(
                ApiResponse.ok(List.of(contract(1, "OVERDUE", LocalDate.of(2026, 11, 1), 1, 0, "50000", "200000"),
                        contract(2, "NOT_RETURNED", LocalDate.of(2026, 11, 2), 1, 0, "500000", "100000"))));

        OperationsReportService.DebtReport r = service.debts(null, null, 20);

        assertThat(r.rentals().contracts()).isEqualTo(2);
        assertThat(r.rentals().outstanding()).isEqualByComparingTo("300000");
        // HĐ 1: 200k − cọc 50k = 150k; HĐ 2: cọc lớn hơn nợ → 0
        assertThat(r.rentals().netOutstanding()).isEqualByComparingTo("150000");
        assertThat(r.rentals().topContracts()).extracting(ReportSourceClients.RentalContract::id).containsExactly(1, 2);
        assertThat(r.totalNetOutstanding()).isEqualByComparingTo("150900");
        assertThat(r.unavailable()).isEmpty();

        when(rental.report(any(), any(), any(), anyBoolean(), any(), any(), any(), anyInt()))
                .thenThrow(new RuntimeException("down"));
        OperationsReportService.DebtReport partial = service.debts(null, null, 20);
        assertThat(partial.unavailable()).containsExactly("rental-service");
        assertThat(partial.totalNetOutstanding()).isEqualByComparingTo("900");
    }

    @Test
    void transfersSummaryCountsStatusesOverdueAndQty() {
        ReportSourceClients.Transfer t1 = new ReportSourceClients.Transfer(1, "PCK-1", "IN_TRANSIT", 1, 2,
                LocalDateTime.of(2026, 11, 20, 8, 0), null, LocalDate.of(2026, 11, 25), null, BigDecimal.TEN);
        ReportSourceClients.Transfer t2 = new ReportSourceClients.Transfer(2, "PCK-2", "DISCREPANCY", 2, 1,
                LocalDateTime.of(2026, 11, 21, 8, 0), null, null, null, BigDecimal.ONE);
        when(inventory.transfers(isNull(), eq("2026-10-31"), eq("2026-11-29"), isNull(), isNull(), isNull(),
                isNull(), isNull(), anyInt())).thenReturn(ApiResponse.ok(List.of(
                        new ReportSourceClients.TransferReport(t1, true,
                                List.of(new ReportSourceClients.TransferItem(1, 5, "SP05", "Chuột", 4, null))),
                        new ReportSourceClients.TransferReport(t2, false,
                                List.of(new ReportSourceClients.TransferItem(2, 5, "SP05", "Chuột", 3, 2))))));

        // overdueDays bỏ trống → inventory dùng cấu hình TRANSFER_OVERDUE_DAYS
        OperationsReportService.TransferReport r = service.transfers(null, null, null, null, null, null, null, null);

        assertThat(r.summary().total()).isEqualTo(2);
        assertThat(r.summary().inTransit()).isEqualTo(1);
        assertThat(r.summary().overdue()).isEqualTo(1);
        assertThat(r.summary().discrepancy()).isEqualTo(1);
        assertThat(r.summary().qtySent()).isEqualTo(7);
        assertThat(r.summary().qtyReceived()).isEqualTo(2);
        assertThat(r.transfers().get(0).fromWarehouseCode()).isEqualTo("HN01");
        assertThat(r.transfers().get(0).toWarehouseCode()).isEqualTo("HCM01");
    }

    @Test
    void compareWarehousesJoinsStockAndRevenue() {
        when(stock.balances(eq(LocalDate.of(2026, 11, 29)), any())).thenReturn(new StockReportService.Balances(
                LocalDate.of(2026, 11, 29), StockReportService.Source.LIVE, List.of(
                        new ReportDao.SnapshotRow(1, 5, 10, 0, 0, 10, 0, 0, new BigDecimal("1000")),
                        new ReportDao.SnapshotRow(1, 6, 0, 0, 0, 0, 2, 0, BigDecimal.ZERO))));
        when(dao.salesDaily(any(), any(), any(), eq(List.of("SALE")), eq(ReportDao.SalesDim.WAREHOUSE)))
                .thenReturn(List.of(new ReportDao.DailyRow(LocalDate.of(2026, 11, 3), 2, 3, new BigDecimal("900"),
                        BigDecimal.ZERO)));
        when(dao.salesDaily(any(), any(), any(), eq(List.of()), eq(ReportDao.SalesDim.WAREHOUSE)))
                .thenReturn(List.of(new ReportDao.DailyRow(LocalDate.of(2026, 11, 3), 2, 3, new BigDecimal("1200"),
                        BigDecimal.ZERO)));

        OperationsReportService.CompareReport r = service.compareWarehouses(null, null, null, null);

        assertThat(r.from()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(r.warehouses()).extracting(OperationsReportService.WarehouseCompare::warehouseCode)
                .containsExactly("HN01", "HCM01");
        OperationsReportService.WarehouseCompare hn = r.warehouses().get(0);
        assertThat(hn.productCount()).isEqualTo(1);
        assertThat(hn.inTransitIn()).isEqualTo(2);
        assertThat(hn.stockValue()).isEqualByComparingTo("1000");
        OperationsReportService.WarehouseCompare hcm = r.warehouses().get(1);
        assertThat(hcm.exportQty()).isEqualTo(3);
        assertThat(hcm.salesRevenue()).isEqualByComparingTo("900");
        assertThat(hcm.totalRevenue()).isEqualByComparingTo("1200");
    }

    @Test
    void transferStatusesAreValidated() {
        assertThatThrownBy(() -> service.transfers(null, null, null, null, null, null, List.of("FOO"), null))
                .extracting("code").isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThatThrownBy(() -> service.transfers(null, null, null, null, null, null, List.of("draft"), null))
                .extracting("code").isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void clientErrorFromSourceKeepsItsCode() {
        feign.Request req = feign.Request.create(feign.Request.HttpMethod.GET, "/x", java.util.Map.of(), null,
                java.nio.charset.StandardCharsets.UTF_8, null);
        byte[] body = "{\"success\":false,\"error\":{\"code\":\"TENANT_NOT_FOUND\",\"message\":\"Tenant không tồn tại\"}}"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(rental.report(any(), any(), any(), anyBoolean(), any(), any(), any(), anyInt()))
                .thenThrow(new feign.FeignException.BadRequest("400", req, body, java.util.Map.of()));
        assertThatThrownBy(() -> service.rentals(null, null, null, null, null)).extracting("code")
                .isEqualTo(ErrorCode.TENANT_NOT_FOUND);

        org.mockito.Mockito.doThrow(new feign.FeignException.InternalServerError("500", req, body, java.util.Map.of()))
                .when(rental).report(any(), any(), any(), anyBoolean(), any(), any(), any(), anyInt());
        assertThatThrownBy(() -> service.rentals(null, null, null, null, null)).extracting("code")
                .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
    }
}
