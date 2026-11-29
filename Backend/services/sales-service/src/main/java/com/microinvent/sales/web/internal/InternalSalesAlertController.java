package com.microinvent.sales.web.internal;

import com.microinvent.common.alert.AlertCandidate;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.sales.service.SalesAlertService;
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

/** API nội bộ cho report-service (T35). */
@Tag(name = "Internal – cảnh báo")
@RestController
@RequestMapping("/internal/alerts")
@Validated
public class InternalSalesAlertController {

    private final SalesAlertService alerts;

    public InternalSalesAlertController(SalesAlertService alerts) {
        this.alerts = alerts;
    }

    @Operation(summary = "Phiếu bán quá hạn thanh toán, phiếu xuất chờ xác nhận lâu")
    @GetMapping
    public ApiResponse<List<AlertCandidate>> alerts(
            @RequestParam(defaultValue = "30") @Min(1) @Max(3650) int debtOverdueDays,
            @RequestParam(defaultValue = "24") @Min(1) @Max(720) int pendingHours) {
        return ApiResponse.ok(alerts.collect(debtOverdueDays, pendingHours));
    }
}
