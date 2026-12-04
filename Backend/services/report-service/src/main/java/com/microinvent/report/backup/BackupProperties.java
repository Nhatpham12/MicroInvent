package com.microinvent.report.backup;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Cấu hình backup (T46, SRS 8.2): mysqldump các database của tenant (mỗi service một DB {@code <service>_<tenant>}),
 * nén .sql.gz, tự động hằng ngày theo {@code cron} + thủ công qua API #72.
 *
 * @param command đường dẫn mysqldump (image report-service cài sẵn gói mysql-client)
 * @param services tiền tố DB cần sao lưu; DB chưa tồn tại thì bỏ qua (ghi rõ trong lịch sử)
 * @param retentionDays file .sql.gz cũ hơn số ngày này bị xóa sau mỗi lần backup thành công
 * @param timeout quá thời gian thì dừng mysqldump, đánh dấu FAILED
 * @param extraArgs tham số thêm cho mysqldump (vd --column-statistics=0 khi client 8.0 dump MariaDB)
 */
@ConfigurationProperties(prefix = "microinvent.backup")
public record BackupProperties(Boolean enabled, String cron, String dir, String command, String host, Integer port,
        String username, String password, List<String> services, Integer retentionDays, Duration timeout,
        List<String> extraArgs) {

    static final List<String> DEFAULT_SERVICES = List.of("identity", "catalog", "inventory", "procurement", "sales",
            "rental", "report", "notification", "file");

    public BackupProperties {
        enabled = enabled == null || enabled;
        cron = cron == null || cron.isBlank() ? "0 0 2 * * *" : cron;
        dir = dir == null || dir.isBlank() ? "./data/backups" : dir;
        command = command == null || command.isBlank() ? "mysqldump" : command;
        host = host == null || host.isBlank() ? "localhost" : host;
        port = port == null ? 3306 : port;
        services = services == null || services.isEmpty() ? DEFAULT_SERVICES : List.copyOf(services);
        retentionDays = retentionDays == null ? 14 : retentionDays;
        timeout = timeout == null ? Duration.ofMinutes(30) : timeout;
        extraArgs = extraArgs == null ? List.of() : List.copyOf(extraArgs);
    }
}
