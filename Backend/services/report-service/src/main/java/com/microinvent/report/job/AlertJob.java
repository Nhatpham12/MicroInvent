package com.microinvent.report.job;

import com.microinvent.report.alert.AlertService;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Quét cảnh báo định kỳ cho từng tenant (T35), mỗi tenant 1 instance nhờ ShedLock "alert-scan". */
@Component
public class AlertJob {

    private static final Logger log = LoggerFactory.getLogger(AlertJob.class);

    private final TenantJobRunner runner;
    private final AlertService alerts;

    public AlertJob(TenantJobRunner runner, AlertService alerts) {
        this.runner = runner;
        this.alerts = alerts;
    }

    @Scheduled(fixedDelayString = "${microinvent.alerts.interval:15m}",
            initialDelayString = "${microinvent.alerts.initial-delay:1m}")
    public void run() {
        // giữ khóa tối đa 30 phút > thời gian gửi tối đa (microinvent.alerts.send-budget, 5 phút) + thời gian hỏi
        // các nguồn → không có 2 instance cùng quét một tenant
        runner.forEachTenant("alert-scan", Duration.ofMinutes(30), Duration.ofSeconds(30), tenant -> {
            AlertService.RunResult r = alerts.runForCurrentTenant();
            if (r.sent() > 0 || r.cleared() > 0 || !r.failedSources().isEmpty()) {
                log.info("Cảnh báo tenant {}: {} đang có, gửi {}, hết {}, nguồn lỗi {}", tenant, r.found(), r.sent(),
                        r.cleared(), r.failedSources());
            }
        });
    }
}
