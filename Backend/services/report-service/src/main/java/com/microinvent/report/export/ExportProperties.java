package com.microinvent.report.export;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Cấu hình xuất file (T46).
 *
 * @param dir thư mục lưu file (con theo tenant); docker mount volume để giữ file khi restart
 * @param retention file giữ bao lâu rồi tự xóa (job chuyển EXPIRED)
 * @param staleAfter job QUEUED / RUNNING quá lâu (instance chết, restart) → FAILED
 * @param maxActivePerUser số job đang chờ / đang chạy tối đa của một người
 * @param threads số job chạy song song trên một instance
 * @param queueCapacity số job chờ tối đa trên một instance
 */
@ConfigurationProperties(prefix = "microinvent.export")
public record ExportProperties(String dir, Duration retention, Duration staleAfter, Integer maxActivePerUser,
        Integer threads, Integer queueCapacity) {

    public ExportProperties {
        dir = dir == null || dir.isBlank() ? "./data/exports" : dir;
        retention = retention == null ? Duration.ofHours(24) : retention;
        staleAfter = staleAfter == null ? Duration.ofMinutes(30) : staleAfter;
        maxActivePerUser = maxActivePerUser == null ? 3 : maxActivePerUser;
        threads = threads == null ? 2 : threads;
        queueCapacity = queueCapacity == null ? 20 : queueCapacity;
    }
}
