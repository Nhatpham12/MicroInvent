package com.microinvent.inventory.service;

import com.microinvent.common.context.TenantContext;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.inventory.client.SettingsClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Số ngày đi đường tối đa của phiếu chuyển không ghi ngày dự kiến (TRANSFER_OVERDUE_DAYS trong system_settings của
 * identity-service) – cùng nguồn với cảnh báo TRANSFER_OVERDUE của report-service. Giữ theo tenant
 * {@value #CACHE_MINUTES} phút để mỗi lần xem danh sách không phải gọi identity; identity lỗi thì dùng giá trị đọc
 * được gần nhất, chưa có thì {@code microinvent.transfer.overdue-days}, và chỉ giữ {@value #RETRY_SECONDS} giây rồi
 * hỏi lại (lần gọi đầu khi identity vừa khởi động có thể quá thời gian chờ).
 */
@Component
public class TransferOverdueSettings {

    static final String KEY = "TRANSFER_OVERDUE_DAYS";
    static final int CACHE_MINUTES = 5;
    static final int RETRY_SECONDS = 30;
    private static final Logger log = LoggerFactory.getLogger(TransferOverdueSettings.class);

    private record Cached(int days, Instant expiresAt) {
    }

    private final SettingsClient client;
    private final Clock clock;
    private final int defaultDays;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public TransferOverdueSettings(SettingsClient client, Clock clock,
            @Value("${microinvent.transfer.overdue-days:3}") int defaultDays) {
        this.client = client;
        this.clock = clock;
        this.defaultDays = defaultDays;
    }

    public int days() {
        String tenant = TenantContext.get() == null ? "" : TenantContext.get();
        Instant now = clock.instant();
        Cached cached = cache.get(tenant);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return cached.days();
        }
        int days;
        Duration keep = Duration.ofMinutes(CACHE_MINUTES);
        try {
            ApiResponse<Map<String, String>> res = client.all();
            days = parse(res == null || res.data() == null ? null : res.data().get(KEY));
        } catch (RuntimeException ex) {
            days = cached != null ? cached.days() : defaultDays;
            // giữ ngắn: không gọi lại (và chờ hết thời gian chờ) ở mọi request lúc identity sập, nhưng cũng không
            // dùng giá trị mặc định suốt 5 phút chỉ vì 1 lần gọi chậm
            keep = Duration.ofSeconds(RETRY_SECONDS);
            log.warn("Không đọc được {} từ identity-service, dùng {} ngày: {}", KEY, days, ex.toString());
        }
        cache.put(tenant, new Cached(days, now.plus(keep)));
        return days;
    }

    /** Thiếu / không phải số / ngoài 1–365 → giá trị mặc định (giống report-service). */
    int parse(String raw) {
        if (raw == null) {
            return defaultDays;
        }
        try {
            int v = Integer.parseInt(raw.trim());
            return v >= 1 && v <= 365 ? v : defaultDays;
        } catch (NumberFormatException ex) {
            return defaultDays;
        }
    }
}
