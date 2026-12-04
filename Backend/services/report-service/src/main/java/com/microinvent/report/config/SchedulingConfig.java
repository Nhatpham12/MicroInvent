package com.microinvent.report.config;

import java.time.Clock;
import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Job định kỳ của report-service (cảnh báo T35, read model T36). ShedLock ghi khóa vào bảng {@code shedlock} của
 * DB tenant đang chạy (DataSource định tuyến theo TenantContext) → nhiều instance thì mỗi tenant chỉ 1 instance chạy
 * một job tại một thời điểm. Tắt toàn bộ job: {@code microinvent.jobs.enabled=false} (test, máy dev).
 */
@Configuration
public class SchedulingConfig {

    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.system(ReportTime.ZONE);
    }

    @Bean
    LockProvider lockProvider(DataSource dataSource) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                .usingDbTime()
                .build());
    }

    @Bean
    LockingTaskExecutor lockingTaskExecutor(LockProvider lockProvider) {
        return new DefaultLockingTaskExecutor(lockProvider);
    }

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(prefix = "microinvent.jobs", name = "enabled", havingValue = "true", matchIfMissing = true)
    static class Enabled {
    }
}
