package com.microinvent.report.alert;

import com.microinvent.common.context.TenantContext;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.client.SettingsClient;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Ngưỡng ngày của cảnh báo lấy từ system_settings (identity-service), đọc 1 lần mỗi lượt quét. identity lỗi thì
 * dùng bản đọc gần nhất của tenant, chưa có thì giá trị mặc định – không bỏ lượt quét.
 */
@Component
public class AlertSettings {

    public static final String TRANSFER_OVERDUE_DAYS = "TRANSFER_OVERDUE_DAYS";
    public static final String RENT_DUE_WARNING_DAYS = "RENT_DUE_WARNING_DAYS";
    public static final String DEBT_OVERDUE_DAYS = "DEBT_OVERDUE_DAYS";

    private static final Logger log = LoggerFactory.getLogger(AlertSettings.class);

    /** Giá trị đã đọc của một lượt quét. */
    public record Values(int transferOverdueDays, int rentDueWarningDays, int debtOverdueDays) {
    }

    private final SettingsClient client;
    private final Map<String, Map<String, String>> lastKnown = new java.util.concurrent.ConcurrentHashMap<>();

    public AlertSettings(SettingsClient client) {
        this.client = client;
    }

    public Values load() {
        String tenant = TenantContext.get() == null ? "" : TenantContext.get();
        Map<String, String> s;
        try {
            ApiResponse<Map<String, String>> res = client.all();
            s = res == null || res.data() == null ? Map.of() : Map.copyOf(res.data());
            lastKnown.put(tenant, s);
        } catch (RuntimeException ex) {
            log.warn("Không đọc được cấu hình từ identity-service, dùng giá trị cũ / mặc định: {}", ex.toString());
            s = lastKnown.getOrDefault(tenant, Map.of());
        }
        return new Values(days(s, TRANSFER_OVERDUE_DAYS, 3, 1, 365), days(s, RENT_DUE_WARNING_DAYS, 7, 0, 365),
                days(s, DEBT_OVERDUE_DAYS, 30, 1, 3650));
    }

    static int days(Map<String, String> s, String key, int def, int min, int max) {
        String raw = s.get(key);
        try {
            int v = raw == null ? def : Integer.parseInt(raw.trim());
            return v >= min && v <= max ? v : def;
        } catch (NumberFormatException ex) {
            return def;
        }
    }
}
