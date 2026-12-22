package com.microinvent.procurement.service;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.event.AuditPayload;
import com.microinvent.common.event.EventTypes;
import com.microinvent.procurement.domain.OutboxEvent;
import com.microinvent.procurement.repository.OutboxEventRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Nhật ký thao tác của procurement-service (UAT-01): event {@value EventTypes#AUDIT_LOG} ghi vào outbox_events của
 * service (OutboxPublisher đẩy đi) trong cùng transaction với thao tác, report-service ghi audit_logs.
 */
@Component
public class ProcurementAudit {

    static final String SERVICE = "procurement-service";

    private final OutboxEventRepository outbox;

    public ProcurementAudit(OutboxEventRepository outbox) {
        this.outbox = outbox;
    }

    /** @param warehouseId kho của chứng từ, để màn Nhật ký lọc được theo kho */
    public void record(String action, String entity, Integer entityId, Integer warehouseId, Object before,
            Object after) {
        UserContext user = UserContextHolder.get();
        AuditPayload payload = new AuditPayload(user.userId(), user.username(),
                warehouseId == null ? null : warehouseId.longValue(), SERVICE, action, entity,
                entityId == null ? null : String.valueOf(entityId), before, after, clientIp());
        OutboxEvent e = new OutboxEvent();
        e.setEventId(UUID.randomUUID().toString());
        e.setEventType(EventTypes.AUDIT_LOG);
        e.setAggregateId(entityId == null ? 0 : entityId);
        e.setPayload(payload.toMap());
        outbox.save(e);
    }

    /**
     * Serial của 1 dòng cho nhật ký: hàng có serial ghi cả danh sách serial (dòng vẫn có số lượng), hàng không serial
     * (null / rỗng) trả null để {@link #snapshot} bỏ khóa – dòng chỉ còn số lượng.
     */
    static List<String> serials(List<String> s) {
        return s == null || s.isEmpty() ? null : List.copyOf(s);
    }

    /** Ảnh chụp các cặp khóa / giá trị (bỏ qua giá trị null). */
    static Map<String, Object> snapshot(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            if (keyValues[i + 1] != null) {
                m.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
            }
        }
        return m;
    }

    /** IP client: gateway gửi X-Forwarded-For (chỉ tin từ proxy nội bộ); không có request thì null. */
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
