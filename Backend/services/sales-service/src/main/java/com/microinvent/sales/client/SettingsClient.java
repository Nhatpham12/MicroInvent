package com.microinvent.sales.client;

import com.microinvent.common.web.ApiResponse;
import java.util.Map;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;

/** Cấu hình hệ thống ở identity-service (system_settings), vd DEBT_OVERDUE_DAYS. */
@FeignClient(name = "identity-service", contextId = "salesSettingsClient",
        url = "${microinvent.clients.identity-url:}", path = "/internal/settings")
public interface SettingsClient {

    @GetMapping
    ApiResponse<Map<String, String>> all();
}
