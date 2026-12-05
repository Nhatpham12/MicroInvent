package com.microinvent.sales.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.sales.client.ProcurementClient;
import com.microinvent.sales.domain.Payment;
import com.microinvent.sales.repository.PaymentRepository;
import com.microinvent.sales.repository.ReceiptPaymentSyncDao;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

class ReceiptPaymentSyncTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-28T03:00:00Z"),
            ZoneId.of("Asia/Ho_Chi_Minh"));

    private ReceiptPaymentSyncDao dao;
    private PaymentRepository payments;
    private ProcurementClient procurement;
    private ReceiptPaymentSync sync;

    @BeforeEach
    void setUp() {
        dao = mock(ReceiptPaymentSyncDao.class);
        payments = mock(PaymentRepository.class);
        procurement = mock(ProcurementClient.class);
        sync = new ReceiptPaymentSync(dao, payments, procurement, TransactionOperations.withoutTransaction(), CLOCK);
    }

    private static Payment paid(Payment.Direction dir, String amount) {
        Payment p = new Payment();
        p.setDirection(dir);
        p.setAmount(new BigDecimal(amount));
        return p;
    }

    @Test
    void sendsTotalRecomputedFromLedgerWithVersionAndMarksSynced() {
        when(dao.version(10)).thenReturn(4L);
        when(payments.findByRefTypeAndRefIdOrderByPaidAtAscIdAsc(Payment.RefType.RECEIPT, 10))
                .thenReturn(List.of(paid(Payment.Direction.OUT, "100000"), paid(Payment.Direction.OUT, "50000"),
                        paid(Payment.Direction.IN, "20000")));

        assertThat(sync.sync(10)).isTrue();

        verify(procurement).updatePaid(10, new ProcurementClient.PaidSummary(new BigDecimal("130000"), 4L));
        verify(dao).markSynced(10, 4L);
    }

    @Test
    void failureIsRecordedForRetryAndNotMarkedSynced() {
        when(dao.version(10)).thenReturn(2L);
        when(payments.findByRefTypeAndRefIdOrderByPaidAtAscIdAsc(Payment.RefType.RECEIPT, 10)).thenReturn(List.of());
        when(procurement.updatePaid(any(), any())).thenThrow(new IllegalStateException("timeout"));

        assertThat(sync.sync(10)).isFalse();

        verify(dao, never()).markSynced(any(), anyLong());
        verify(dao).markFailed(eq(10), anyString(), eq(LocalDateTime.now(CLOCK)));
    }

    @Test
    void nothingToSendWhenNoPaymentYet() {
        when(dao.version(10)).thenReturn(0L);
        assertThat(sync.sync(10)).isTrue();
        verify(procurement, never()).updatePaid(any(), any());
    }
}
