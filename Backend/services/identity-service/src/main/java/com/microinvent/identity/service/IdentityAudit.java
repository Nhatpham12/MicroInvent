package com.microinvent.identity.service;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.event.AuditPayload;
import com.microinvent.common.event.EventTypes;
import com.microinvent.tenant.outbox.OutboxWriter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Nhật ký thao tác của identity-service (UAT – bổ sung nhật ký cho đăng nhập, người dùng, mật khẩu, cấu hình):
 * event {@value EventTypes#AUDIT_LOG} ghi vào outbox_events cùng transaction với thao tác, OutboxRelay đẩy lên
 * RabbitMQ, report-service ghi audit_logs (màn Nhật ký thao tác).
 * <p>
 * Không bao giờ đưa mật khẩu, hash, OTP, token vào before/after.
 */
@Component
public class IdentityAudit {

    static final String SERVICE = "identity-service";
    static final String USER = "USER";
    static final String SYSTEM_SETTING = "SYSTEM_SETTING";

    private final OutboxWriter outbox;

    public IdentityAudit(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    /** Thao tác của người đang đăng nhập (lấy từ UserContext do gateway gắn). */
    public void record(String action, String entity, Integer entityId, Object before, Object after) {
        UserContext user = UserContextHolder.get();
        write(user.userId(), user.username(), user.currentWarehouseId(), action, entity, entityId, before, after,
                clientIp());
    }

    /**
     * Thao tác chưa có UserContext (đăng nhập, đặt lại mật khẩu qua OTP): ghi nhận theo chính tài khoản đó.
     *
     * @param ip IP client đã lấy sẵn (null thì đọc từ request hiện tại)
     */
    public void recordAs(Integer userId, String username, String action, Integer entityId, Object after,
            String ip) {
        write(userId == null ? null : userId.longValue(), username, null, action, USER, entityId, null, after,
                StringUtils.hasText(ip) ? ip : clientIp());
    }

    private void write(Long userId, String username, Long warehouseId, String action, String entity,
            Integer entityId, Object before, Object after, String ip) {
        AuditPayload payload = new AuditPayload(userId, username, warehouseId, SERVICE, action, entity,
                entityId == null ? null : String.valueOf(entityId), before, after, ip);
        outbox.append(EventTypes.AUDIT_LOG, entity, entityId, payload.toMap());
    }

    /** Ảnh chụp các trường không nhạy cảm (bỏ qua giá trị null). */
    static Map<String, Object> snapshot(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            if (keyValues[i + 1] != null) {
                m.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
            }
        }
        return m;
    }

    /** IP client: gateway gửi X-Forwarded-For; không có request (job nền) thì null. */
    private static String clientIp() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs)) {
            return null;
        }
        HttpServletRequest req = attrs.getRequest();
        String forwarded = req.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            return forwarded.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }
}
