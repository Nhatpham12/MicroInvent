package com.microinvent.report.config;

import com.microinvent.report.export.ExportProperties;
import java.util.concurrent.Executor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Thread pool chạy nền cho xuất file (T46) và backup thủ công. Pool có giới hạn + hàng đợi có giới hạn: đầy thì
 * từ chối (API trả 429) thay vì dồn vô hạn. Context tenant / người dùng do service tự đặt trong task.
 */
@Configuration
public class AsyncConfig {

    @Bean(name = "reportExportExecutor", destroyMethod = "shutdown")
    Executor reportExportExecutor(ExportProperties props) {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(props.threads());
        ex.setMaxPoolSize(props.threads());
        ex.setQueueCapacity(props.queueCapacity());
        ex.setThreadNamePrefix("report-export-");
        ex.setWaitForTasksToCompleteOnShutdown(true);
        ex.setAwaitTerminationSeconds(30);
        ex.initialize();
        return ex;
    }

    /** Backup: mỗi lúc 1 bản trên một instance (khóa ShedLock chặn chạy trùng giữa các instance). */
    @Bean(name = "backupExecutor", destroyMethod = "shutdown")
    Executor backupExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(1);
        ex.setMaxPoolSize(1);
        ex.setQueueCapacity(4);
        ex.setThreadNamePrefix("report-backup-");
        ex.initialize();
        return ex;
    }
}
