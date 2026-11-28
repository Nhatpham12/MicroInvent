package com.microinvent.notification.service;

import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.notification.client.IdentityClient;
import com.microinvent.notification.web.internal.CreateNotificationRequest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Xác định người nhận cảnh báo: danh sách userIds gửi kèm, hoặc (không gửi userIds) mọi người dùng của kho
 * theo identity-service (#54), lọc theo roles nếu có. Gọi ngoài transaction để không giữ kết nối DB khi chờ mạng.
 */
@Component
public class RecipientResolver {

    private static final Logger log = LoggerFactory.getLogger(RecipientResolver.class);

    private final IdentityClient identity;

    public RecipientResolver(IdentityClient identity) {
        this.identity = identity;
    }

    public List<Integer> resolve(CreateNotificationRequest req) {
        if (req.userIds() != null && !req.userIds().isEmpty()) {
            return List.copyOf(new LinkedHashSet<>(req.userIds()));
        }
        if (req.warehouseId() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Cần userIds hoặc warehouseId để biết người nhận");
        }
        List<String> roles = req.roles() == null || req.roles().isEmpty() ? null : req.roles();
        ApiResponse<List<IdentityClient.Recipient>> res;
        try {
            res = identity.byWarehouse(req.warehouseId(), roles);
        } catch (RuntimeException ex) {
            log.warn("Không lấy được người dùng của kho {}: {}", req.warehouseId(), ex.toString());
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE,
                    "Không lấy được danh sách người dùng của kho, thử lại sau");
        }
        Set<Integer> ids = new LinkedHashSet<>();
        if (res != null && res.data() != null) {
            for (IdentityClient.Recipient r : res.data()) {
                if (r.id() != null) {
                    ids.add(r.id());
                }
            }
        }
        return new ArrayList<>(ids);
    }
}
