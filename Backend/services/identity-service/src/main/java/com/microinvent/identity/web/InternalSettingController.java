package com.microinvent.identity.web;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.identity.service.SettingService;
import com.microinvent.identity.web.dto.SettingResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Cấu hình hệ thống cho service khác (X-Internal-Key) – vd sales đọc DEBT_OVERDUE_DAYS. */
@Tag(name = "Internal")
@RestController
@RequestMapping("/internal/settings")
public class InternalSettingController {

    private final SettingService settingService;

    public InternalSettingController(SettingService settingService) {
        this.settingService = settingService;
    }

    @Operation(summary = "Toàn bộ cấu hình dạng { key: value }")
    @GetMapping
    public ApiResponse<Map<String, String>> all() {
        Map<String, String> result = new LinkedHashMap<>();
        for (SettingResponse s : settingService.list()) {
            result.put(s.key(), s.value());
        }
        return ApiResponse.ok(result);
    }
}
