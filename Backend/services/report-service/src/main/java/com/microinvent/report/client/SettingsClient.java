package com.microinvent.report.client;

import com.microinvent.common.web.ApiResponse;
import java.util.Map;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;

/** Cấu hình hệ thống ở identity-service (TRANSFER_OVERDUE_DAYS, RENT_DUE_WARNING_DAYS, DEBT_OVERDUE_DAYS...). */
@FeignClient(name = "identity-service", contextId = "reportSettingsClient",
        url = "${microinvent.clients.identity-url:}", path = "/internal/settings")
public interface SettingsClient {

    @GetMapping
    ApiResponse<Map<String, String>> all();
}
