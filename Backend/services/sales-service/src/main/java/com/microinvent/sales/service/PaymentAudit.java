package com.microinvent.sales.service;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.event.AuditPayload;
import com.microinvent.common.event.EventTypes;
import com.microinvent.sales.domain.Payment;
import com.microinvent.tenant.outbox.OutboxWriter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Nhật ký thao tác cho thanh toán (UAT): mỗi lần ghi thu / chi / hoàn tiền phát event {@value EventTypes#AUDIT_LOG}
 * vào outbox_events cùng transaction với dòng payments, report-service ghi audit_logs. warehouseId = kho của chứng
 * từ để màn Nhật ký lọc được theo kho.
 */
@Component
public class PaymentAudit {

    static final String SERVICE = "sales-service";
    static final String ENTITY = "PAYMENT";

    private final OutboxWriter outbox;

    public PaymentAudit(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    /** @param action PAYMENT_IN (thu / NCC hoàn) hoặc PAYMENT_OUT (chi NCC / hoàn khách) theo chiều tiền */
    public void recordCreated(Payment p, String refCode, Integer warehouseId) {
        UserContext user = UserContextHolder.get();
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("refType", p.getRefType().name());
        after.put("refId", p.getRefId());
        after.put("refCode", refCode);
        after.put("direction", p.getDirection().name());
        after.put("method", p.getMethod().name());
        after.put("amount", p.getAmount());
        if (p.getBankRef() != null) {
            after.put("bankRef", p.getBankRef());
        }
        String action = p.getDirection() == Payment.Direction.IN ? "PAYMENT_IN" : "PAYMENT_OUT";
        AuditPayload payload = new AuditPayload(user.userId(), user.username(),
                warehouseId == null ? null : warehouseId.longValue(), SERVICE, action, ENTITY,
                String.valueOf(p.getId()), null, after, clientIp());
        outbox.append(EventTypes.AUDIT_LOG, ENTITY, p.getId() == null ? null : p.getId().intValue(),
                payload.toMap());
    }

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
