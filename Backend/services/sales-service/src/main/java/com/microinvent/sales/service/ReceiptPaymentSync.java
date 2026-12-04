package com.microinvent.sales.service;

import com.microinvent.sales.client.ProcurementClient;
import com.microinvent.sales.config.SalesTime;
import com.microinvent.sales.domain.Payment;
import com.microinvent.sales.repository.PaymentRepository;
import com.microinvent.sales.repository.ReceiptPaymentSyncDao;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Đồng bộ tổng đã trả NCC của phiếu nhập sang procurement (paid_amount / payment_status).
 * <ul>
 * <li>Tổng luôn tính lại từ sổ payments lúc gửi, kèm version của dòng receipt_payment_sync (đọc cùng snapshot):
 * procurement chỉ ghi khi version mới hơn → gửi lặp / đến ngược thứ tự không ghi đè số mới.</li>
 * <li>Gửi lỗi: ghi last_error, hẹn thử lại; {@code ReceiptPaymentSyncJob} gửi lại tới khi thành công.</li>
 * <li>Gọi Feign ngoài transaction DB.</li>
 * </ul>
 */
@Component
public class ReceiptPaymentSync {

    private static final Logger log = LoggerFactory.getLogger(ReceiptPaymentSync.class);

    private final ReceiptPaymentSyncDao dao;
    private final PaymentRepository payments;
    private final ProcurementClient procurement;
    private final TransactionOperations readTx;
    private final Clock clock;

    @Autowired
    public ReceiptPaymentSync(ReceiptPaymentSyncDao dao, PaymentRepository payments, ProcurementClient procurement,
            PlatformTransactionManager txManager) {
        this(dao, payments, procurement, readOnly(txManager), Clock.system(SalesTime.ZONE));
    }

    ReceiptPaymentSync(ReceiptPaymentSyncDao dao, PaymentRepository payments, ProcurementClient procurement,
            TransactionOperations readTx, Clock clock) {
        this.dao = dao;
        this.payments = payments;
        this.procurement = procurement;
        this.readTx = readTx;
        this.clock = clock;
    }

    private static TransactionOperations readOnly(PlatformTransactionManager txManager) {
        TransactionTemplate t = new TransactionTemplate(txManager);
        t.setReadOnly(true);
        return t;
    }

    private record Snapshot(long version, BigDecimal paid) {
    }

    /** @return true nếu procurement đã nhận */
    public boolean sync(Integer receiptId) {
        Snapshot s = readTx.execute(st -> new Snapshot(dao.version(receiptId), paidToSupplier(payments, receiptId)));
        if (s == null || s.version() <= 0) {
            return true;
        }
        try {
            procurement.updatePaid(receiptId, new ProcurementClient.PaidSummary(s.paid(), s.version()));
            dao.markSynced(receiptId, s.version());
            return true;
        } catch (RuntimeException ex) {
            log.warn("Chưa đồng bộ được số đã trả của phiếu nhập {} (version {}), sẽ thử lại: {}", receiptId,
                    s.version(), ex.toString());
            try {
                dao.markFailed(receiptId, ex.toString(), LocalDateTime.now(clock));
            } catch (RuntimeException dbEx) {
                log.warn("Không ghi được lỗi đồng bộ phiếu nhập {}: {}", receiptId, dbEx.toString());
            }
            return false;
        }
    }

    /** Tổng đã trả NCC của phiếu nhập theo sổ payments (OUT cộng, IN trừ). */
    static BigDecimal paidToSupplier(PaymentRepository payments, Integer receiptId) {
        return payments.findByRefTypeAndRefIdOrderByPaidAtAscIdAsc(Payment.RefType.RECEIPT, receiptId).stream()
                .map(x -> x.signedFor(Payment.Direction.OUT))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
