package com.microinvent.sales.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Bật @Scheduled cho job đồng bộ số đã trả NCC (ReceiptPaymentSyncJob); tắt: microinvent.payment-sync.enabled=false. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "microinvent.payment-sync", name = "enabled", havingValue = "true",
        matchIfMissing = true)
public class PaymentSyncSchedulingConfig {
}
