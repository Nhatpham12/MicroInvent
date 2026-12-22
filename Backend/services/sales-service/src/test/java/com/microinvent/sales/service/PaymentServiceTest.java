package com.microinvent.sales.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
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
import com.microinvent.sales.domain.SalesReturn;
import com.microinvent.sales.repository.PaymentRepository;
import com.microinvent.sales.repository.ReceiptPaymentSyncDao;
import com.microinvent.sales.repository.SalesDocumentDao;
import com.microinvent.sales.repository.SalesReturnRepository;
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
import org.mockito.InOrder;
import org.springframework.transaction.support.TransactionOperations;

class PaymentServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-28T03:00:00Z"),
            ZoneId.of("Asia/Ho_Chi_Minh"));

    private PaymentRepository payments;
    private SalesDocumentDao documents;
    private SalesReturnRepository salesReturns;
    private ProcurementClient procurement;
    private ReceiptPaymentSyncDao receiptLocks;
    private ReceiptPaymentSync receiptSync;
    private PaymentService service;
    private PaymentAudit audit;

    @BeforeEach
    void setUp() {
        payments = mock(PaymentRepository.class);
        documents = mock(SalesDocumentDao.class);
        salesReturns = mock(SalesReturnRepository.class);
        procurement = mock(ProcurementClient.class);
        receiptLocks = mock(ReceiptPaymentSyncDao.class);
        receiptSync = mock(ReceiptPaymentSync.class);
        audit = mock(PaymentAudit.class);
        service = new PaymentService(payments, documents, salesReturns, procurement, receiptLocks, receiptSync,
                TransactionOperations.withoutTransaction(), CLOCK, audit);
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
                new BigDecimal(paid), "UNPAID", null, new BigDecimal(depositUsed), LocalDateTime.of(2026, 10, 25, 8, 0));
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
        verify(audit).recordCreated(any(Payment.class), any(), eq(1));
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
        verify(audit, never()).recordCreated(any(), any(), any());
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
    void slipWithCompletedReturnRefundsOnlyOverpaymentAndPointsToSalesReturn() {
        // Trả đủ 1.000.000 rồi trả hàng: tiền khách được nằm ở refundAmount của phiếu đổi trả, returned_credit = 0
        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "1000000", "0")));
        when(salesReturns.existsByExportSlipIdAndStatusIn(eq(10), any())).thenReturn(true);

        assertThatThrownBy(() -> service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.OUT, "1",
                Payment.Method.CASH))).satisfies(t -> {
                    assertThat(code(t)).isEqualTo(ErrorCode.VALIDATION_ERROR);
                    assertThat(((BusinessException) t).getDetails().toString()).contains("SALES_RETURN");
                });

        // Phiếu hàng đổi được bù 300.000 (returned_credit) mà khách vẫn trả đủ 1.000.000 → dư 300.000, hoàn được
        when(salesReturns.existsByExportSlipIdAndStatusIn(eq(10), any())).thenReturn(false);
        SalesDocumentDao.SlipRow exchange = slip("SALE", "EXPORTED", "1000000", "0");
        when(documents.lockSlip(10)).thenReturn(Optional.of(new SalesDocumentDao.SlipRow(exchange.id(),
                exchange.code(), "SALE", 1, 3, NullNode.getInstance(), "EXPORTED", exchange.exportDate(),
                exchange.totalAmount(), exchange.depositAmount(), exchange.paidAmount(), "PAID", null,
                exchange.depositUsed(), exchange.createdAt(), new BigDecimal("300000"))));
        assertThatThrownBy(() -> service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.OUT, "300000.01",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verify(payments, never()).saveAndFlush(any());

        service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.OUT, "300000", Payment.Method.CASH));
        verify(documents).updateSlipPayment(10, new BigDecimal("700000"), "PAID");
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

    /** Phiếu đổi trả 10 nhận tại kho 1, hoàn tất 27/11, phải hoàn thật cho khách 900.000. */
    private static SalesReturn salesReturn(SalesReturn.Status status) {
        SalesReturn r = new SalesReturn();
        r.setId(10);
        r.setCode("PDT-2026-0010");
        r.setReturnWarehouseId(1);
        r.setStatus(status);
        r.setRefundAmount(new BigDecimal("900000"));
        r.setCompletedAt(LocalDateTime.of(2026, 11, 27, 9, 0));
        return r;
    }

    @Test
    void salesReturnRefundLimitedToRefundAmountAndLeavesSlipUntouched() {
        when(salesReturns.lock(10)).thenReturn(Optional.of(salesReturn(SalesReturn.Status.COMPLETED)));
        when(payments.findByRefTypeAndRefIdOrderByPaidAtAscIdAsc(Payment.RefType.SALES_RETURN, 10))
                .thenReturn(List.of(paid(Payment.Direction.OUT, "500000")));

        assertThatThrownBy(() -> service.create(req(Payment.RefType.SALES_RETURN, Payment.Direction.OUT, "400000.01",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.VALIDATION_ERROR));

        PaymentResult r = service.create(req(Payment.RefType.SALES_RETURN, Payment.Direction.OUT, "400000",
                Payment.Method.CASH));
        assertThat(r.document().refType()).isEqualTo(Payment.RefType.SALES_RETURN);
        assertThat(r.document().paidAmount()).isEqualByComparingTo("900000");
        assertThat(r.document().outstanding()).isEqualByComparingTo("0");
        assertThat(r.document().paymentStatus()).isEqualTo("PAID");
        verify(documents, never()).updateSlipPayment(any(), any(), any());
        // Hoàn tiền đổi trả cũng vào Nhật ký thao tác, theo mã phiếu đổi trả và kho nhận trả (lần vượt số không ghi)
        verify(audit).recordCreated(any(Payment.class), eq("PDT-2026-0010"), eq(1));
    }

    @Test
    void salesReturnRefundRules() {
        // chiều IN / trừ cọc → 400, không cần đọc phiếu
        assertThatThrownBy(() -> service.create(req(Payment.RefType.SALES_RETURN, Payment.Direction.IN, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.VALIDATION_ERROR));
        assertThatThrownBy(() -> service.create(req(Payment.RefType.SALES_RETURN, Payment.Direction.OUT, "1",
                Payment.Method.DEPOSIT_DEDUCT))).satisfies(t -> assertThat(code(t))
                .isEqualTo(ErrorCode.VALIDATION_ERROR));
        // không có phiếu → 404
        assertThatThrownBy(() -> service.create(req(Payment.RefType.SALES_RETURN, Payment.Direction.OUT, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.NOT_FOUND));
        // chưa hoàn tất → 409
        when(salesReturns.lock(10)).thenReturn(Optional.of(salesReturn(SalesReturn.Status.COMPLETING)));
        assertThatThrownBy(() -> service.create(req(Payment.RefType.SALES_RETURN, Payment.Direction.OUT, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.CONFLICT));
        // kho khác → 403
        when(salesReturns.lock(10)).thenReturn(Optional.of(salesReturn(SalesReturn.Status.COMPLETED)));
        login("SALES", false, Set.of(2L));
        assertThatThrownBy(() -> service.create(req(Payment.RefType.SALES_RETURN, Payment.Direction.OUT, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.WAREHOUSE_FORBIDDEN));
        // trước ngày hoàn tất → 400
        login("SALES", false, Set.of(1L));
        PaymentRequest early = new PaymentRequest(Payment.RefType.SALES_RETURN, 10, Payment.Direction.OUT,
                BigDecimal.ONE, Payment.Method.CASH, null, LocalDateTime.of(2026, 11, 26, 9, 0), null);
        assertThatThrownBy(() -> service.create(early))
                .satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verify(payments, never()).saveAndFlush(any());
    }

    @Test
    void cancelledSlipAcceptsRefundOnly() {
        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("SALE", "CANCELLED", "150000", "0")));

        assertThatThrownBy(() -> service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.IN, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.CONFLICT));

        PaymentResult r = service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.OUT, "150000",
                Payment.Method.CASH));
        assertThat(r.document().paymentStatus()).isEqualTo("UNPAID");
        verify(documents).updateSlipPayment(10, new BigDecimal("0"), "UNPAID");
    }

    @Test
    void cashRefundLimitedToCashPartAndDepositPartGoesBackToDeposit() {
        // đã thu 100k, toàn bộ bằng trừ cọc (cọc 200k, đã trừ 100k)
        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "100000", "100000")));

        assertThatThrownBy(() -> service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.OUT, "100000",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.VALIDATION_ERROR));
        assertThatThrownBy(() -> service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.OUT, "100001",
                Payment.Method.DEPOSIT_DEDUCT))).satisfies(t -> assertThat(code(t))
                .isEqualTo(ErrorCode.VALIDATION_ERROR));

        PaymentResult r = service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.OUT, "100000",
                Payment.Method.DEPOSIT_DEDUCT));
        assertThat(r.document().paidAmount()).isEqualByComparingTo("0");
        assertThat(r.document().depositRemaining()).isEqualByComparingTo("200000");
    }

    @Test
    void paidAtMustBeAfterYear2000AndNotBeforeSlipCreation() {
        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "0", "0")));
        // trả trước ngày xuất (01/11) nhưng sau ngày lập phiếu (25/10) → ghi được
        service.create(new PaymentRequest(Payment.RefType.EXPORT_SLIP, 10, Payment.Direction.IN, BigDecimal.TEN,
                Payment.Method.CASH, null, LocalDateTime.of(2026, 10, 27, 9, 0), null));
        org.mockito.Mockito.clearInvocations(payments);
        for (LocalDateTime bad : List.of(LocalDateTime.of(0, 1, 1, 0, 0), LocalDateTime.of(-5000, 1, 1, 0, 0),
                LocalDateTime.of(2026, 10, 24, 23, 0))) {
            PaymentRequest r = new PaymentRequest(Payment.RefType.EXPORT_SLIP, 10, Payment.Direction.IN,
                    BigDecimal.TEN, Payment.Method.CASH, null, bad, null);
            assertThatThrownBy(() -> service.create(r))
                    .satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.VALIDATION_ERROR));
        }
        verify(payments, never()).saveAndFlush(any());
    }

    @Test
    void sameBankRefTwiceOnSameSlipIsConflict() {
        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "0", "0")));
        when(payments.existsByRefTypeAndRefIdAndDirectionAndBankRefIgnoreCase(Payment.RefType.EXPORT_SLIP, 10,
                Payment.Direction.IN, "VCB123")).thenReturn(true);

        assertThatThrownBy(() -> service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.IN, "100000",
                Payment.Method.BANK_TRANSFER))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.CONFLICT));
        verify(payments, never()).saveAndFlush(any());
    }

    @Test
    void idempotencyKeyReplaysInsteadOfWritingTwice() {
        Payment done = new Payment();
        done.setId(77L);
        done.setRefType(Payment.RefType.EXPORT_SLIP);
        done.setRefId(10);
        done.setDirection(Payment.Direction.IN);
        done.setMethod(Payment.Method.CASH);
        done.setAmount(new BigDecimal("100000"));
        when(payments.findByIdempotencyKey("k-1")).thenReturn(Optional.of(done));
        when(documents.findSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "100000", "0")));

        PaymentResult r = service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.IN, "100000",
                Payment.Method.CASH), " k-1 ");

        assertThat(r.payment().id()).isEqualTo(77L);
        assertThat(r.document().paidAmount()).isEqualByComparingTo("100000");
        verify(payments, never()).saveAndFlush(any());

        assertThatThrownBy(() -> service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.IN, "200000",
                Payment.Method.CASH), "k-1")).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.CONFLICT));
        // cùng key, khác bankRef → 409
        assertThatThrownBy(() -> service.create(new PaymentRequest(Payment.RefType.EXPORT_SLIP, 10,
                Payment.Direction.IN, new BigDecimal("100000"), Payment.Method.CASH, "FT9", null, null), "k-1"))
                .satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    void concurrentSameKeyReturnsTheWinnersPayment() {
        Payment winner = new Payment();
        winner.setId(88L);
        winner.setRefType(Payment.RefType.EXPORT_SLIP);
        winner.setRefId(10);
        winner.setDirection(Payment.Direction.IN);
        winner.setMethod(Payment.Method.CASH);
        winner.setAmount(new BigDecimal("1"));
        when(payments.findByIdempotencyKey("k-3")).thenReturn(Optional.empty(), Optional.of(winner));
        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "0", "0")));
        when(documents.findSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "1", "0")));
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataIntegrityViolationException("uq_payment_idempotency"))
                .when(payments).saveAndFlush(any(Payment.class));

        PaymentResult r = service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.IN, "1",
                Payment.Method.CASH), "k-3");

        assertThat(r.payment().id()).isEqualTo(88L);
    }

    @Test
    void salesCannotReplaySupplierPaymentByKey() {
        login("SALES", true, Set.of());
        assertThatThrownBy(() -> service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "1",
                Payment.Method.CASH), "kr")).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.FORBIDDEN));
        verify(payments, never()).findByIdempotencyKey(any());
    }

    @Test
    void newPaymentStoresIdempotencyKey() {
        when(documents.lockSlip(10)).thenReturn(Optional.of(slip("SALE", "EXPORTED", "0", "0")));
        when(payments.findByIdempotencyKey("k-2")).thenReturn(Optional.empty());

        service.create(req(Payment.RefType.EXPORT_SLIP, Payment.Direction.IN, "1", Payment.Method.CASH), "k-2");

        verify(payments).saveAndFlush(org.mockito.ArgumentMatchers.argThat(p -> "k-2".equals(p.getIdempotencyKey())));
    }

    // ------------------------------------------------------------------ phiếu nhập

    private static ProcurementClient.ReceiptInfo receipt(String status) {
        return receipt(status, "SUPPLIER");
    }

    private static ProcurementClient.ReceiptInfo receipt(String status, String sourceType) {
        return new ProcurementClient.ReceiptInfo(10, "PNK-2026-0010", 1, sourceType, 4, "NCC01", "Công ty A",
                status, LocalDateTime.of(2026, 11, 2, 8, 0), new BigDecimal("500000"), BigDecimal.ZERO, "UNPAID",
                LocalDateTime.of(2026, 10, 28, 8, 0));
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
    void supplierPaymentLocksOnlyThisReceiptBumpsVersionThenSyncs() {
        when(procurement.info(10)).thenReturn(ApiResponse.ok(receipt("CONFIRMED")));
        when(receiptLocks.lock(10)).thenReturn(3L);
        when(payments.findByRefTypeAndRefIdOrderByPaidAtAscIdAsc(Payment.RefType.RECEIPT, 10))
                .thenReturn(List.of(paid(Payment.Direction.OUT, "300000"), paid(Payment.Direction.IN, "50000")));

        assertThatThrownBy(() -> service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "250001",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verify(receiptSync, never()).sync(any());

        PaymentResult r = service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "250000",
                Payment.Method.CASH));

        assertThat(r.document().paymentStatus()).isEqualTo("PAID");
        InOrder order = inOrder(procurement, receiptLocks, payments, receiptSync);
        order.verify(procurement).info(10);
        order.verify(receiptLocks).ensureRow(10);
        order.verify(receiptLocks).lock(10);
        order.verify(payments).saveAndFlush(any());
        order.verify(receiptLocks).bumpVersion(10, 3L);
        order.verify(receiptSync).sync(10);
    }

    @Test
    void supplierPaymentRules() {
        when(procurement.info(10)).thenReturn(ApiResponse.ok(receipt("DRAFT")));
        assertThatThrownBy(() -> service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.CONFLICT));

        assertThatThrownBy(() -> service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "1",
                Payment.Method.DEPOSIT_DEDUCT))).satisfies(t -> assertThat(code(t))
                .isEqualTo(ErrorCode.VALIDATION_ERROR));

        when(procurement.info(10)).thenReturn(ApiResponse.ok(receipt("CONFIRMED", "RETAIL_CUSTOMER")));
        assertThatThrownBy(() -> service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.CONFLICT));

        login("SALES", true, Set.of());
        assertThatThrownBy(() -> service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.FORBIDDEN));
        verify(payments, never()).saveAndFlush(any());
    }

    @Test
    void cancelledReceiptAcceptsSupplierRefundOnly() {
        when(procurement.info(10)).thenReturn(ApiResponse.ok(receipt("CANCELLED")));
        when(payments.findByRefTypeAndRefIdOrderByPaidAtAscIdAsc(Payment.RefType.RECEIPT, 10))
                .thenReturn(List.of(paid(Payment.Direction.OUT, "60000")));

        assertThatThrownBy(() -> service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.CONFLICT));

        PaymentResult r = service.create(req(Payment.RefType.RECEIPT, Payment.Direction.IN, "60000",
                Payment.Method.CASH));
        assertThat(r.document().paidAmount()).isEqualByComparingTo("0");
        verify(receiptSync).sync(10);
    }

    @Test
    void procurementDownIs503() {
        when(procurement.info(10)).thenThrow(new IllegalStateException("refused"));
        assertThatThrownBy(() -> service.create(req(Payment.RefType.RECEIPT, Payment.Direction.OUT, "1",
                Payment.Method.CASH))).satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        verify(receiptLocks, never()).ensureRow(any());
    }

    // ------------------------------------------------------------------ lịch sử

    @Test
    void listRejectsDatesOutsideDatetimeRange() {
        for (java.time.LocalDate bad : List.of(java.time.LocalDate.of(9999, 12, 31), java.time.LocalDate.MAX,
                java.time.LocalDate.of(1, 1, 1))) {
            assertThatThrownBy(() -> service.list(null, null, null, null, null, bad,
                    org.springframework.data.domain.Pageable.unpaged()))
                    .satisfies(t -> assertThat(code(t)).isEqualTo(ErrorCode.VALIDATION_ERROR));
        }
    }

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
