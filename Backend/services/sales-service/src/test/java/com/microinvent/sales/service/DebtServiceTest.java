package com.microinvent.sales.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.common.web.PageResponse;
import com.microinvent.sales.client.ProcurementClient;
import com.microinvent.sales.domain.Payment;
import com.microinvent.sales.repository.PaymentRepository;
import com.microinvent.sales.repository.SalesDocumentDao;
import com.microinvent.sales.web.dto.CustomerDebtResponse;
import com.microinvent.sales.web.dto.OverdueDebtResponse;
import com.microinvent.sales.web.dto.SupplierDebtResponse;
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

class DebtServiceTest {

    /** Hôm nay 28/11/2026. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-28T03:00:00Z"),
            ZoneId.of("Asia/Ho_Chi_Minh"));
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private SalesDocumentDao documents;
    private PaymentRepository payments;
    private ProcurementClient procurement;
    private SettingsProvider settings;
    private DebtService service;

    @BeforeEach
    void setUp() {
        documents = mock(SalesDocumentDao.class);
        payments = mock(PaymentRepository.class);
        procurement = mock(ProcurementClient.class);
        settings = mock(SettingsProvider.class);
        when(settings.debtOverdueDays()).thenReturn(30);
        service = new DebtService(documents, payments, procurement, settings, CLOCK);
        UserContextHolder.set(new UserContext(1L, "kt", Set.of("ACCOUNTANT"), Set.of(), true, null));
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    private static JsonNode customer(String code, String name) {
        return MAPPER.valueToTree(Map.of("code", code, "name", name, "phone", "0909"));
    }

    private static SalesDocumentDao.SlipRow slip(int id, Integer customerId, String name, LocalDate exported,
            LocalDate due, String total, String paid, String deposit) {
        return new SalesDocumentDao.SlipRow(id, "PXK-" + id, "SALE", 1, customerId, customer("KH" + customerId, name),
                "EXPORTED", exported.atTime(10, 0), new BigDecimal(total), new BigDecimal(deposit),
                new BigDecimal(paid), "PARTIAL", due, BigDecimal.ZERO, exported.atTime(9, 0));
    }

    @Test
    void customersGroupedSortedByOutstandingWithDepositAndOverdue() {
        when(documents.unpaidSaleSlips(isNull(), isNull(), isNull())).thenReturn(List.of(
                // khách 1: 1 phiếu xuất 10/10 (49 ngày, quá 30) + 1 phiếu mới, cọc 100k chưa trừ
                slip(1, 1, "An", LocalDate.of(2026, 10, 10), null, "500000", "100000", "0"),
                slip(2, 1, "An", LocalDate.of(2026, 11, 25), null, "300000", "0", "100000"),
                // khách 2: nợ nhiều hơn, hạn ghi trên phiếu 30/11 chưa tới
                slip(3, 2, "Bình", LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 30), "2000000", "0", "0")));

        PageResponse<CustomerDebtResponse> page = service.customers(null, null, null, false, 30, 0, 20);

        assertThat(page.content()).extracting(CustomerDebtResponse::customerId).containsExactly(2, 1);
        CustomerDebtResponse an = page.content().get(1);
        assertThat(an.slipCount()).isEqualTo(2);
        assertThat(an.outstanding()).isEqualByComparingTo("700000");
        assertThat(an.depositRemaining()).isEqualByComparingTo("100000");
        assertThat(an.netOutstanding()).isEqualByComparingTo("600000");
        assertThat(an.overdueAmount()).isEqualByComparingTo("400000");
        assertThat(an.overdueSlipCount()).isEqualTo(1);
        assertThat(an.oldestExportDate()).isEqualTo(LocalDate.of(2026, 10, 10));
        assertThat(page.content().get(0).overdueSlipCount()).isZero();

        assertThat(service.customers(null, null, "bìn", false, 30, 0, 20).content()).hasSize(1);
        assertThat(service.customers(null, null, null, true, 30, 0, 20).content())
                .extracting(CustomerDebtResponse::customerId).containsExactly(1);
    }

    @Test
    void receivableSummaryTotalsTopCustomersAndOverdueSlips() {
        when(documents.unpaidSaleSlips(List.of(1, 2), null, null)).thenReturn(List.of(
                slip(1, 1, "An", LocalDate.of(2026, 10, 10), null, "500000", "100000", "0"),
                slip(2, 1, "An", LocalDate.of(2026, 11, 25), null, "300000", "0", "100000"),
                slip(3, 2, "Bình", LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 30), "2000000", "0", "0")));

        DebtService.ReceivableSummary s = service.receivableSummary(List.of(1, 2), null, 1);

        assertThat(s.overdueDays()).isEqualTo(30);
        assertThat(s.customerCount()).isEqualTo(2);
        assertThat(s.slipCount()).isEqualTo(3);
        assertThat(s.outstanding()).isEqualByComparingTo("2700000");
        assertThat(s.netOutstanding()).isEqualByComparingTo("2600000");
        assertThat(s.overdueAmount()).isEqualByComparingTo("400000");
        assertThat(s.overdueSlipCount()).isEqualTo(1);
        assertThat(s.overdueCustomerCount()).isEqualTo(1);
        assertThat(s.topCustomers()).extracting(CustomerDebtResponse::customerId).containsExactly(2);
        assertThat(s.overdueSlips()).extracting(OverdueDebtResponse::slipId).containsExactly(1);
    }

    @Test
    void overdueUsesDueDateOrThirtyDaysFromExport() {
        when(documents.unpaidSaleSlips(isNull(), isNull(), isNull())).thenReturn(List.of(
                slip(1, 1, "An", LocalDate.of(2026, 10, 29), null, "100", "0", "0"),   // đúng 30 ngày → quá hạn
                slip(2, 1, "An", LocalDate.of(2026, 10, 30), null, "100", "0", "0"),   // 29 ngày → chưa
                slip(3, 2, "Bình", LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27), "100", "0", "0"),
                slip(4, 2, "Bình", LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 28), "100", "0", "0")));

        List<OverdueDebtResponse> rows = service.overdue(null, null, 30, 0, 20).content();

        assertThat(rows).extracting(OverdueDebtResponse::slipId).containsExactly(3, 1);
        assertThat(rows.get(0).daysOverdue()).isEqualTo(1);
        assertThat(rows.get(1).daysOverdue()).isZero();
        assertThat(rows.get(1).daysSinceExport()).isEqualTo(30);
        assertThat(rows.get(1).dueDate()).isEqualTo(LocalDate.of(2026, 11, 28));
    }

    @Test
    void singleWarehouseUserScopedAndForbiddenOnOtherWarehouse() {
        UserContextHolder.set(new UserContext(2L, "tk", Set.of("MANAGER"), Set.of(3L), false, null));
        when(documents.unpaidSaleSlips(eq(List.of(3)), isNull(), isNull())).thenReturn(List.of());

        assertThat(service.customers(null, null, null, false, 30, 0, 20).totalElements()).isZero();
        verify(documents).unpaidSaleSlips(eq(List.of(3)), isNull(), isNull());
        assertThatThrownBy(() -> service.overdue(9, null, 30, 0, 20))
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(ErrorCode.WAREHOUSE_FORBIDDEN);
    }

    @Test
    void defaultOverdueDaysComesFromSetting() {
        when(settings.debtOverdueDays()).thenReturn(45);
        when(documents.unpaidSaleSlips(isNull(), isNull(), isNull())).thenReturn(List.of(
                slip(1, 1, "An", LocalDate.of(2026, 10, 29), null, "100", "0", "0"),     // 30 ngày < 45
                slip(2, 1, "An", LocalDate.of(2026, 10, 14), null, "100", "0", "0")));   // 45 ngày → quá hạn

        assertThat(service.overdue(null, null, null, 0, 20).content())
                .extracting(OverdueDebtResponse::slipId).containsExactly(2);
        assertThat(service.customers(null, null, null, true, null, 0, 20).content().get(0).overdueSlipCount())
                .isEqualTo(1);
        // tham số overdueDays của request vẫn ưu tiên hơn cấu hình
        assertThat(service.overdue(null, null, 30, 0, 20).content()).hasSize(2);
    }

    @Test
    void retailSlipsWithoutCustomerAreGroupedAsKhachLe() {
        when(documents.unpaidSaleSlips(isNull(), isNull(), isNull())).thenReturn(List.of(
                slip(1, null, "Người qua đường", LocalDate.of(2026, 10, 1), null, "500", "0", "0"),
                slip(2, null, "Người khác", LocalDate.of(2026, 11, 27), null, "300", "0", "0"),
                slip(3, 2, "Bình", LocalDate.of(2026, 11, 20), null, "100", "0", "0")));

        List<CustomerDebtResponse> rows = service.customers(null, null, null, false, 30, 0, 20).content();

        assertThat(rows).hasSize(2);
        CustomerDebtResponse retail = rows.get(0);
        assertThat(retail.customerId()).isNull();
        assertThat(retail.customerName()).isEqualTo(DebtService.RETAIL_NAME);
        assertThat(retail.outstanding()).isEqualByComparingTo("800");
        List<OverdueDebtResponse> overdue = service.overdue(null, null, 30, 0, 20).content();
        assertThat(overdue).extracting(OverdueDebtResponse::slipId).containsExactly(1);
        assertThat(overdue.get(0).customerName()).isEqualTo(DebtService.RETAIL_NAME);
    }

    @Test
    void pagingInMemory() {
        when(documents.unpaidSaleSlips(any(), any(), any())).thenReturn(List.of(
                slip(1, 1, "A", LocalDate.of(2026, 11, 1), null, "300", "0", "0"),
                slip(2, 2, "B", LocalDate.of(2026, 11, 1), null, "200", "0", "0"),
                slip(3, 3, "C", LocalDate.of(2026, 11, 1), null, "100", "0", "0")));

        PageResponse<CustomerDebtResponse> p = service.customers(null, null, null, false, 30, 1, 2);
        assertThat(p.content()).extracting(CustomerDebtResponse::customerId).containsExactly(3);
        assertThat(p.totalElements()).isEqualTo(3);
        assertThat(p.totalPages()).isEqualTo(2);
        assertThat(service.customers(null, null, null, false, 30, 5, 2).content()).isEmpty();
    }

    private static ProcurementClient.ReceiptInfo receipt(int id, int supplierId, int warehouseId, String total) {
        return new ProcurementClient.ReceiptInfo(id, "PNK-" + id, warehouseId, "SUPPLIER", supplierId,
                "NCC" + supplierId, "NCC số " + supplierId, "CONFIRMED", LocalDateTime.of(2026, 11, id, 8, 0),
                new BigDecimal(total), BigDecimal.ZERO, "UNPAID", null);
    }

    private static Payment pay(int receiptId, Payment.Direction dir, String amount) {
        Payment p = new Payment();
        p.setRefType(Payment.RefType.RECEIPT);
        p.setRefId(receiptId);
        p.setDirection(dir);
        p.setAmount(new BigDecimal(amount));
        return p;
    }

    @Test
    void suppliersUseLedgerAndSkipFullyPaidAndOtherWarehouses() {
        UserContextHolder.set(new UserContext(2L, "ql", Set.of("MANAGER"), Set.of(1L), false, null));
        when(procurement.payables(null, null)).thenReturn(ApiResponse.ok(List.of(
                receipt(1, 7, 1, "1000"), receipt(2, 7, 1, "500"), receipt(3, 8, 1, "300"),
                receipt(4, 9, 2, "999"))));
        when(payments.findByRefTypeAndRefIdIn(eq(Payment.RefType.RECEIPT), anyList())).thenReturn(List.of(
                pay(1, Payment.Direction.OUT, "400"), pay(1, Payment.Direction.IN, "100"),
                pay(3, Payment.Direction.OUT, "300")));

        List<SupplierDebtResponse> rows = service.suppliers(null, null, null, 0, 20).content();

        assertThat(rows).hasSize(1);
        SupplierDebtResponse s = rows.get(0);
        assertThat(s.supplierId()).isEqualTo(7);
        assertThat(s.receiptCount()).isEqualTo(2);
        assertThat(s.paidAmount()).isEqualByComparingTo("300");
        assertThat(s.outstanding()).isEqualByComparingTo("1200");
        assertThat(s.oldestReceiptDate()).isEqualTo(LocalDateTime.of(2026, 11, 1, 8, 0));
    }
}
