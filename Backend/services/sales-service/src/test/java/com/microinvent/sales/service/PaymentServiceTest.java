package com.microinvent.sales.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.node.NullNode;
import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.sales.client.ProcurementClient;
import com.microinvent.sales.domain.Payment;
import com.microinvent.sales.repository.PaymentRepository;
import com.microinvent.sales.repository.SalesDocumentDao;
import com.microinvent.sales.web.dto.PaymentRequest;
import com.microinvent.sales.web.dto.PaymentResult;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PaymentServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-28T03:00:00Z"),
            ZoneId.of("Asia/Ho_Chi_Minh"));

    private PaymentRepository payments;
    private SalesDocumentDao documents;
    private ProcurementClient procurement;
    private PaymentService service;

    @BeforeEach
    void setUp() {
        payments = mock(PaymentRepository.class);
        documents = mock(SalesDocumentDao.class);
        procurement = mock(ProcurementClient.class);
        service = new PaymentService(payments, documents, procurement, CLOCK);
        when(payments.saveAndFlush(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            p.setId(100L);
            return p;
        });
        login("ACCOUNTANT", true, Set.of());
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    private static void login(String role, boolean all, Set<Long> warehouses) {
        UserContextHolder.set(new UserContext(5L, "u", Set.of(role), warehouses, all, null));
    }

    /** Phiếu bán kho 1: tổng 1.000.000, cọc 200.000 (đã trừ depositUsed), đã thu paid. */
    private static SalesDocumentDao.SlipRow slip(String type, String status, String paid, String depositUsed) {
        return new SalesDocumentDao.SlipRow(10, "PXK-2026-0010", type, 1, 3, NullNode.getInstance(), status,
                LocalDateTime.of(2026, 11, 1, 9, 0), new BigDecimal("1000000"), new BigDecimal("200000"),
                new BigDecimal(paid), "UNPAID", null, new BigDecimal(depositUsed));
    }

    private static PaymentRequest req(Payment.RefType type, Payment.Direction dir, String amount,
            Payment.Method method) {
        return new PaymentRequest(type, 10, dir, new BigDecimal(amount), method,
                method == Payment.Method.BANK_TRANSFER ? "VCB123" : null, null, " ghi chú ");
    }

    private static ErrorCode code(Throwable t) {
        return ((BusinessException) t).getCode();
    }

    @Test
    void partialCashPaymentUpdatesSlipToPartial() {
        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "0", "0")));

        PaymentResult r = service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.IN, "300000",
                Payment.Method.CASH));

        verify(documents).updateSlipPayment(10, new BigDecimal("300000"), "PARTIAL");
        assertThat(r.document().outstanding()).isEqualByComparingTo("700000");
        assertThat(r.payment().note()).isEqualTo("ghi chú");
        assertThat(r.payment().paidAt()).isEqualTo(LocalDateTime.now(CLOCK));
        assertThat(r.payment().createdBy()).isEqualTo(5);
    }

    @Test
    void fullPaymentMarksPaid() {
        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "400000", "0")));

        service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.IN, "600000",
                Payment.Method.BANK_TRANSFER));

        verify(documents).updateSlipPayment(10, new BigDecimal("1000000"), "PAID");
    }

    @Test
    void cannotPayMoreThanOutstanding() {
        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "900000", "0")));

        assertThatThrownBy(() -> service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.IN, "100000.01",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verify(payments, never()).saveAndFlush(any());
    }

    @Test
    void depositDeductLimitedToRemainingDeposit() {
        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "150000", "150000")));

        assertThatThrownBy(() -> service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.IN, "60000",
                Payment.Method.DEPOSIT_DEDUCT))).satisfies(t -> assertThat(code(t))
                .isEqualTo(ErrorCode.VALIDATION_ERROR));

        PaymentResult ok = service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.IN, "50000",
                Payment.Method.DEPOSIT_DEDUCT));
        assertThat(ok.document().depositRemaining()).isEqualByComparingTo("0");
        assertThat(ok.document().paidAmount()).isEqualByComparingTo("200000");
    }

    @Test
    void refundLowersPaidAndCannotExceedIt() {
        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "300000", "0")));

        assertThatThrownBy(() -> service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.OUT, "300001",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.VALIDATION_ERROR));

        service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.OUT, "300000", Payment.Method.CASH));
        verify(documents).updateSlipPayment(10, new BigDecimal("0"), "UNPAID");
    }

    @Test
    void onlyConfirmedOrExportedSaleSlipsTakePayments() {
        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("SALE", "PENDING", "0", "0")));
        assertThatThrownBy(() -> service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.IN, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.CONFLICT));

        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("DAMAGED", "EXPORTED", "0", "0")));
        assertThatThrownBy(() -> service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.IN, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    void salesOfOtherWarehouseIsForbidden() {
        login("SALES", false, Set.of(2L));
        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "0", "0")));

        assertThatThrownBy(() -> service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.IN, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.WAREHOUSE_FORBIDDEN));
    }

    @Test
    void bankTransferNeedsReferenceAndFutureDateRejected() {
        PaymentRequest noRef = new PaymentRequest(Payment.RefType.EXPORT_SLIP, 10, Payment.Direction.IN,
                BigDecimal.TEN, Payment.Method.BANK_TRANSFER, " ", null, null);
        assertThatThrownBy(() -> service.create(noRef))
                .satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.VALIDATION_ERROR));

        PaymentRequest future = new PaymentRequest(Payment.RefType.EXPORT_SLIP, 10, Payment.Direction.IN,
                BigDecimal.TEN, Payment.Method.CASH, null, LocalDateTime.now(CLOCK).plusDays(1), null);
        assertThatThrownBy(() -> service.create(future))
                .satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.VALIDATION_ERROR));
    }

    @Test
    void rentalNotSupportedYet() {
        assertThatThrownBy(() -> service.create(req(Payment.RefType.RENTAL, Payment.Direction.IN, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.BAD_REQUEST));
    }

    // ------------------------------------------------------------------ phiếu nhập

    private static ProcurementClient.ReceiptInfo receipt(String status) {
        return new ProcurementClient.ReceiptInfo(10, "PNK-2026-0010", 1, "SUPPLIER", 4, "NCC01", "Công ty A",
                status, LocalDateTime.of(2026, 11, 2, 8, 0), new BigDecimal("500000"), BigDecimal.ZERO, "UNPAID");
    }

    private static Payment paid(Payment.Direction dir, String amount) {
        Payment p = new Payment();
        p.setRefType(Payment.RefType.RECEIPT);
        p.setRefId(10);
        p.setDirection(dir);
        p.setAmount(new BigDecimal(amount));
        return p;
    }

    @Test
    void supplierPaymentCountsLedgerAndSyncsProcurement() {
        when(procurement.info(10)).thenReturn(ApiResponse.ok(receipt("CONFIRMED")));
        when(payments.findByRefTypeAndRefIdOrderByPaidAtAscIdAsc(Payment.RefType.RECEIPT, 10))
                .thenReturn(List.of(paid(Payment.Direction.OUT, "300000"), paid(Payment.Direction.IN, "50000")));

        assertThatThrownBy(() -> service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "250001",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.VALIDATION_ERROR));

        PaymentResult r = service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "250000",
                Payment.Method.CASH));

        verify(documents, org.mockito.Mockito.times(2)).lockPaymentsOf("RECEIPT", 10);
        assertThat(r.document().paymentStatus()).isEqualTo("PAID");
        verify(procurement).updatePaid(eq(10), eq(new ProcurementClient.PaidSummary(new BigDecimal("500000"))));
    }

    @Test
    void supplierPaymentRules() {
        when(procurement.info(10)).thenReturn(ApiResponse.ok(receipt("DRAFT")));
        assertThatThrownBy(() -> service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.CONFLICT));

        assertThatThrownBy(() -> service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "1",
                Payment.Method.DEPOSIT_DEDUCT))).satisfies(t -> assertThat(code(t))
                .isEqualTo(ErrorCode.VALIDATION_ERROR));

        login("SALES", true, Set.of());
        assertThatThrownBy(() -> service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void procurementDownIs503AndSyncFailureDoesNotFailPayment() {
        when(procurement.info(10)).thenThrow(new IllegalStateException("refused"));
        assertThatThrownBy(() -> service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));

        org.mockito.Mockito.reset(procurement);
        when(procurement.info(10)).thenReturn(ApiResponse.ok(receipt("CONFIRMED")));
        when(procurement.updatePaid(any(), any())).thenThrow(new IllegalStateException("refused"));
        PaymentResult r = service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "100",
                Payment.Method.CASH));
        assertThat(r.payment().id()).isEqualTo(100L);
    }

    // ------------------------------------------------------------------ lịch sử

    @Test
    void listForSingleWarehouseUserNeedsOwnSlip() {
        login("SALES", false, Set.of(1L));
        assertThatThrownBy(() -> service.list(null, null, null, null, null, null, null))
                .satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.WAREHOUSE_FORBIDDEN));

        when(documents.findSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "0", "0")));
        when(payments.search(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(org.springframework.data.domain.Page.empty());
        assertThat(service.list(Payment.RefType.EXPORT_SLIP, 10, null, null, null, null,
                org.springframework.data.domain.Pageable.unpaged()).content()).isEmpty();
    }
}
