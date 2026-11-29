package com.microinvent.report.job;

import com.microinvent.report.readmodel.StockMovementLoader;
import com.microinvent.report.readmodel.StockSnapshotService;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Job read model báo cáo (T36): nạp biến động tồn định kỳ, chụp tồn cuối ngày. */
@Component
public class ReadModelJobs {

    private static final Logger log = LoggerFactory.getLogger(ReadModelJobs.class);

    private final TenantJobRunner runner;
    private final StockMovementLoader movements;
    private final StockSnapshotService snapshots;
    private final Clock clock;

    public ReadModelJobs(TenantJobRunner runner, StockMovementLoader movements, StockSnapshotService snapshots,
            Clock clock) {
        this.runner = runner;
        this.movements = movements;
        this.snapshots = snapshots;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${microinvent.read-model.movement-interval:2m}",
            initialDelayString = "${microinvent.read-model.initial-delay:45s}")
    public void loadMovements() {
        runner.forEachTenant("stock-movement-feed", Duration.ofMinutes(10), Duration.ofSeconds(10), tenant -> {
            int n = movements.loadForCurrentTenant();
            if (n > 0) {
                log.info("Read model tenant {}: nạp {} biến động tồn", tenant, n);
            }
        });
    }

    /** 23:55 giờ Việt Nam: chụp tồn cuối ngày (chạy lại trong ngày thì ghi đè). */
    @Scheduled(cron = "${microinvent.read-model.snapshot-cron:0 55 23 * * *}", zone = "Asia/Ho_Chi_Minh")
    public void snapshot() {
        LocalDate today = LocalDate.now(clock);
        runner.forEachTenant("stock-snapshot", Duration.ofMinutes(30), Duration.ofMinutes(1), tenant -> {
            int n = snapshots.snapshot(today);
            log.info("Read model tenant {}: chụp tồn ngày {} – {} dòng", tenant, today, n);
        });
    }
}
