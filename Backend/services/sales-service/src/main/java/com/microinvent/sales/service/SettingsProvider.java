package com.microinvent.sales.service;

import com.microinvent.common.context.TenantContext;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.sales.client.SettingsClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Đọc cấu hình hệ thống từ identity-service, nhớ 1 phút theo tenant. identity lỗi thì dùng bản nhớ gần nhất,
 * chưa có thì giá trị mặc định – không làm hỏng màn công nợ.
 */
@Component
public class SettingsProvider {

    public static final String DEBT_OVERDUE_DAYS = "DEBT_OVERDUE_DAYS";
    public static final int DEFAULT_OVERDUE_DAYS = 30;
    static final Duration TTL = Duration.ofMinutes(1);

    private static final Logger log = LoggerFactory.getLogger(SettingsProvider.class);

    private record Cached(Map<String, String> values, Instant at) {
    }

    private final SettingsClient client;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    @Autowired
    public SettingsProvider(SettingsClient client) {
        this(client, Clock.systemUTC());
    }

    SettingsProvider(SettingsClient client, Clock clock) {
        this.client = client;
        this.clock = clock;
    }

    /** Số ngày nợ cho phép khi phiếu không ghi hạn thanh toán (cấu hình DEBT_OVERDUE_DAYS, 1..3650). */
    public int debtOverdueDays() {
        String raw = settings().get(DEBT_OVERDUE_DAYS);
        try {
            int days = raw == null ? DEFAULT_OVERDUE_DAYS : Integer.parseInt(raw.trim());
            return days >= 1 && days <= 3650 ? days : DEFAULT_OVERDUE_DAYS;
        } catch (NumberFormatException ex) {
            return DEFAULT_OVERDUE_DAYS;
        }
    }

    private Map<String, String> settings() {
        String tenant = TenantContext.get() == null ? "" : TenantContext.get();
        Cached c = cache.get(tenant);
        Instant now = clock.instant();
        if (c != null && c.at().plus(TTL).isAfter(now)) {
            return c.values();
        }
        try {
            ApiResponse<Map<String, String>> res = client.all();
            Map<String, String> values = res == null || res.data() == null ? Map.of() : Map.copyOf(res.data());
            cache.put(tenant, new Cached(values, now));
            return values;
        } catch (RuntimeException ex) {
            log.warn("Không đọc được cấu hình từ identity-service: {}", ex.toString());
            return c != null ? c.values() : Map.of();
        }
    }
}
