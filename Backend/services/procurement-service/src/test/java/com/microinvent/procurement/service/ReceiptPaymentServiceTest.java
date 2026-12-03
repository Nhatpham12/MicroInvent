package com.microinvent.procurement.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.procurement.domain.GoodsReceipt;
import com.microinvent.procurement.repository.GoodsReceiptRepository;
import com.microinvent.procurement.web.internal.ReceiptPaymentInfo;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ReceiptPaymentServiceTest {

    private GoodsReceiptRepository receipts;
    private ReceiptPaymentService service;

    @BeforeEach
    void setUp() {
        receipts = mock(GoodsReceiptRepository.class);
        service = new ReceiptPaymentService(receipts);
    }

    private static GoodsReceipt receipt(GoodsReceipt.Status status) {
        GoodsReceipt r = new GoodsReceipt();
        r.setId(4);
        r.setCode("PNK-2026-0004");
        r.setWarehouseId(1);
        r.setSupplierId(9);
        r.setPartnerSnapshot(Map.of("code", "NCC09", "name", "Công ty B"));
        r.setReceiptDate(LocalDateTime.of(2026, 11, 3, 8, 0));
        r.setStatus(status);
        r.setTotalAmount(new BigDecimal("1000"));
        return r;
    }

    @Test
    void updatePaidSetsStatusFromAbsoluteAmount() {
        GoodsReceipt r = receipt(GoodsReceipt.Status.CONFIRMED);
        when(receipts.lock(4)).thenReturn(Optional.of(r));
        when(receipts.updatePaymentIfNewer(eq(4), any(), anyString(), anyLong())).thenReturn(1);

        assertThat(service.updatePaid(4, new BigDecimal("400"), 1).paymentStatus()).isEqualTo("PARTIAL");
        assertThat(service.updatePaid(4, new BigDecimal("1000"), 2).paymentStatus()).isEqualTo("PAID");
        ReceiptPaymentInfo info = service.updatePaid(4, BigDecimal.ZERO, 3);
        assertThat(info.paymentStatus()).isEqualTo("UNPAID");
        assertThat(info.supplierName()).isEqualTo("Công ty B");
        assertThat(info.paidAmount()).isEqualByComparingTo("0");
        verify(receipts).updatePaymentIfNewer(4, new BigDecimal("1000"), "PAID", 2L);
    }

    @Test
    void staleVersionIsIgnoredAndReturnsCurrentAmount() {
        GoodsReceipt r = receipt(GoodsReceipt.Status.CONFIRMED);
        r.setPaidAmount(new BigDecimal("1000"));
        r.setPaymentStatus(GoodsReceipt.PaymentStatus.PAID);
        when(receipts.lock(4)).thenReturn(Optional.of(r));
        when(receipts.updatePaymentIfNewer(eq(4), any(), anyString(), anyLong())).thenReturn(0);

        ReceiptPaymentInfo info = service.updatePaid(4, new BigDecimal("400"), 1);

        assertThat(info.paidAmount()).isEqualByComparingTo("1000");
        assertThat(info.paymentStatus()).isEqualTo("PAID");
    }

    @Test
    void cancelledReceiptStillAcceptsSupplierRefund() {
        when(receipts.lock(4)).thenReturn(Optional.of(receipt(GoodsReceipt.Status.CANCELLED)));
        when(receipts.updatePaymentIfNewer(eq(4), any(), anyString(), anyLong())).thenReturn(1);

        assertThat(service.updatePaid(4, BigDecimal.ZERO, 5).paymentStatus()).isEqualTo("UNPAID");
    }

    @Test
    void draftReceiptCannotBePaid() {
        when(receipts.lock(4)).thenReturn(Optional.of(receipt(GoodsReceipt.Status.DRAFT)));
        assertThatThrownBy(() -> service.updatePaid(4, BigDecimal.ONE, 1))
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThatThrownBy(() -> service.info(5))
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(ErrorCode.NOT_FOUND);
    }
}
