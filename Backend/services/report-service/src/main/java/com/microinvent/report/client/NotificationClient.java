package com.microinvent.report.client;

import com.microinvent.common.web.ApiResponse;
import java.util.List;
import java.util.Map;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/** Tạo cảnh báo cho người dùng của kho (notification-service, POST /internal/notifications). */
@FeignClient(name = "notification-service", contextId = "reportNotificationClient",
        url = "${microinvent.clients.notification-url:}", path = "/internal/notifications")
public interface NotificationClient {

    @PostMapping
    ApiResponse<Map<String, Integer>> create(@RequestBody Request req);

    /**
     * Không gửi userIds → mọi người dùng thấy kho warehouseId, lọc theo roles. dedupeKey: gửi lại cùng khóa (sau khi
     * hết thời gian chờ) thì người đã nhận không bị tạo thêm.
     */
    record Request(Integer warehouseId, String type, String title, String message, String refType, Integer refId,
            List<String> roles, String dedupeKey) {
    }
}
