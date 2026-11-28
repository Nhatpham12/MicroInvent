package com.microinvent.procurement.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

        assertThat(service.updatePaid(4, new BigDecimal("400")).paymentStatus()).isEqualTo("PARTIAL");
        assertThat(service.updatePaid(4, new BigDecimal("1000")).paymentStatus()).isEqualTo("PAID");
        ReceiptPaymentInfo info = service.updatePaid(4, BigDecimal.ZERO);
        assertThat(info.paymentStatus()).isEqualTo("UNPAID");
        assertThat(info.supplierName()).isEqualTo("Công ty B");
        assertThat(info.paidAmount()).isEqualByComparingTo("0");
        verify(receipts).updatePayment(4, new BigDecimal("1000"), GoodsReceipt.PaymentStatus.PAID);
    }

    @Test
    void draftReceiptCannotBePaid() {
        when(receipts.lock(4)).thenReturn(Optional.of(receipt(GoodsReceipt.Status.DRAFT)));
        assertThatThrownBy(() -> service.updatePaid(4, BigDecimal.ONE))
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThatThrownBy(() -> service.info(5))
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(ErrorCode.NOT_FOUND);
    }
}
