package com.microinvent.report.web;

import com.microinvent.common.security.RequireRoles;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.report.DashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Dashboard (SRS 7.1.3, sheet API Nhật #70). */
@Tag(name = "Dashboard")
@RestController
@RequestMapping("/api/v1/dashboard")
@Validated
public class DashboardController {

    private final DashboardService service;

    public DashboardController(DashboardService service) {
        this.service = service;
    }

    @Operation(summary = "Tổng tồn, doanh thu hôm nay, biểu đồ nhập / xuất (days ngày, mặc định 7), hàng đang chuyển "
            + "đến, phiếu chuyển chờ duyệt, cảnh báo – theo warehouseIds hoặc toàn bộ phạm vi người xem")
    @GetMapping
    @RequireRoles
    public ApiResponse<DashboardService.Dashboard> dashboard(@RequestParam(required = false) List<Integer> warehouseIds,
            @RequestParam(defaultValue = "7") @Min(1) @Max(366) int days) {
        return ApiResponse.ok(service.dashboard(warehouseIds, days));
    }
}
