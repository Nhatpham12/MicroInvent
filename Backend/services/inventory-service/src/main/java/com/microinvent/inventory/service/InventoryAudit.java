package com.microinvent.inventory.service;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.event.AuditPayload;
import com.microinvent.common.event.EventTypes;
import com.microinvent.tenant.outbox.OutboxWriter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Nhật ký thao tác của inventory-service (UAT-01): event {@value EventTypes#AUDIT_LOG} ghi vào outbox_events trong
 * cùng transaction với thao tác (rollback thì không có dòng nhật ký), report-service ghi audit_logs.
 * warehouseId = kho của đối tượng (phiếu chuyển: kho nguồn) để màn Nhật ký lọc được theo kho.
 */
@Component
public class InventoryAudit {

    static final String SERVICE = "inventory-service";

    private final OutboxWriter outbox;

    public InventoryAudit(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    /**
     * @param action CREATE / UPDATE / CHANGE_STATUS / SUBMIT / APPROVE / SHIP...
     * @param entity WAREHOUSE / MIN_STOCK / HOLD / DAMAGED / TRANSFER / STOCKTAKE
     */
    public void record(String action, String entity, Number entityId, Integer warehouseId, Object before,
            Object after) {
        UserContext user = UserContextHolder.get();
        String id = entityId == null ? null : String.valueOf(entityId);
        AuditPayload payload = new AuditPayload(user.userId(), user.username(),
                warehouseId == null ? null : warehouseId.longValue(), SERVICE, action, entity, id, before, after,
                clientIp());
        // aggregate_id là cột INT: id kiểu Long (giữ hàng) vượt INT thì để 0, entityId trong payload vẫn đủ.
        Integer aggregateId = entityId == null || entityId.longValue() > Integer.MAX_VALUE ? null : entityId.intValue();
        outbox.append(EventTypes.AUDIT_LOG, entity, aggregateId, payload.toMap());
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
