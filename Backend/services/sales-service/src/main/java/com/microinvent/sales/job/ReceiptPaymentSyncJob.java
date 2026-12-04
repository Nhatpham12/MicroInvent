package com.microinvent.sales.job;

import com.microinvent.common.context.TenantContext;
import com.microinvent.sales.config.SalesTime;
import com.microinvent.sales.repository.ReceiptPaymentSyncDao;
import com.microinvent.sales.service.ReceiptPaymentSync;
import com.microinvent.tenant.starter.TenantProperties;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Gửi lại số đã trả NCC cho các phiếu nhập chưa đồng bộ xong (procurement chậm / tắt lúc ghi thanh toán).
 * Chạy nhiều instance cùng lúc vẫn đúng vì procurement chỉ nhận version mới hơn.
 */
@Component
@ConditionalOnProperty(prefix = "microinvent.payment-sync", name = "enabled", havingValue = "true",
        matchIfMissing = true)
public class ReceiptPaymentSyncJob {

    private static final Logger log = LoggerFactory.getLogger(ReceiptPaymentSyncJob.class);
    static final int BATCH = 50;

    private final ReceiptPaymentSyncDao dao;
    private final ReceiptPaymentSync sync;
    private final Set<String> tenants;

    public ReceiptPaymentSyncJob(ReceiptPaymentSyncDao dao, ReceiptPaymentSync sync, TenantProperties props) {
        this.dao = dao;
        this.sync = sync;
        Set<String> all = new LinkedHashSet<>(props.getTenants());
        all.add(props.getDefaultTenant());
        this.tenants = all;
    }

    @Scheduled(fixedDelayString = "${microinvent.payment-sync.interval:30s}",
            initialDelayString = "${microinvent.payment-sync.initial-delay:20s}")
    public void run() {
        for (String tenant : tenants) {
            TenantContext.set(tenant);
            try {
                for (Integer receiptId : dao.pending(LocalDateTime.now(SalesTime.ZONE), BATCH)) {
                    if (!sync.sync(receiptId)) {
                        break; // procurement đang lỗi: thử lại lượt sau, không gọi dồn cả lô
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("Job đồng bộ thanh toán NCC tenant {}: {}", tenant, ex.toString());
            } finally {
                TenantContext.clear();
            }
        }
    }
}
