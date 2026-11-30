package com.microinvent.report.job;

import com.microinvent.report.backup.BackupProperties;
import com.microinvent.report.backup.BackupService;
import com.microinvent.report.export.ExportJobService;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Job định kỳ T46: backup tự động hằng ngày, dọn file xuất hết hạn / job xuất treo. Chạy cho từng tenant. */
@Component
public class HousekeepingJob {

    private static final Logger log = LoggerFactory.getLogger(HousekeepingJob.class);

    private final TenantJobRunner runner;
    private final BackupService backups;
    private final BackupProperties backupProps;
    private final ExportJobService exports;

    public HousekeepingJob(TenantJobRunner runner, BackupService backups, BackupProperties backupProps,
            ExportJobService exports) {
        this.runner = runner;
        this.backups = backups;
        this.backupProps = backupProps;
        this.exports = exports;
    }

    @Scheduled(cron = "${microinvent.backup.cron:0 0 2 * * *}", zone = "Asia/Ho_Chi_Minh")
    public void dailyBackup() {
        if (!backupProps.enabled()) {
            return;
        }
        runner.forEachTenant("backup-daily", backupProps.timeout().plusMinutes(10), Duration.ofMinutes(5),
                tenant -> backups.runScheduledForCurrentTenant().ifPresent(b -> log.info(
                        "Backup tự động tenant {}: {} {}", tenant, b.status(), b.error() == null ? "" : b.error())));
    }

    @Scheduled(fixedDelayString = "${microinvent.export.cleanup-interval:15m}", initialDelayString = "2m")
    public void exportCleanup() {
        runner.forEachTenant("export-cleanup", Duration.ofMinutes(10), Duration.ofSeconds(30), tenant -> {
            int[] r = exports.housekeepCurrentTenant();
            if (r[0] > 0 || r[1] > 0) {
                log.info("Dọn xuất file tenant {}: {} job treo, {} file hết hạn", tenant, r[0], r[1]);
            }
        });
    }
}
