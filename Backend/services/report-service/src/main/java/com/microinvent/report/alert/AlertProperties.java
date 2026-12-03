package com.microinvent.report.alert;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Cấu hình quét cảnh báo (microinvent.alerts.*). Ngưỡng nghiệp vụ theo ngày (TRANSFER_OVERDUE_DAYS,
 * RENT_DUE_WARNING_DAYS, DEBT_OVERDUE_DAYS) lấy từ system_settings của identity-service, xem {@link AlertSettings}.
 *
 * @param interval        chu kỳ quét
 * @param holdWithinHours giữ hàng sẽ hết hạn trong số giờ này thì cảnh báo
 * @param pendingHours    phiếu chờ duyệt / xác nhận quá số giờ này thì nhắc
 * @param repeatHours     cảnh báo vẫn còn (chưa xử lý) thì nhắc lại sau số giờ này
 * @param maxPerRun       số cảnh báo gửi tối đa mỗi lượt mỗi tenant (phần còn lại gửi lượt sau)
 * @param sendBudget      thời gian gửi tối đa mỗi lượt mỗi tenant – luôn ngắn hơn thời gian giữ khóa ShedLock của
 *                        AlertJob để không có 2 instance cùng gửi
 */
@ConfigurationProperties(prefix = "microinvent.alerts")
public record AlertProperties(Duration interval, Integer holdWithinHours, Integer pendingHours, Integer repeatHours,
        Integer maxPerRun, Duration sendBudget) {

    public AlertProperties {
        interval = interval == null ? Duration.ofMinutes(15) : interval;
        holdWithinHours = holdWithinHours == null ? 24 : holdWithinHours;
        pendingHours = pendingHours == null ? 24 : pendingHours;
        repeatHours = repeatHours == null ? 24 : repeatHours;
        maxPerRun = maxPerRun == null ? 200 : maxPerRun;
        sendBudget = sendBudget == null ? Duration.ofMinutes(5) : sendBudget;
    }
}
