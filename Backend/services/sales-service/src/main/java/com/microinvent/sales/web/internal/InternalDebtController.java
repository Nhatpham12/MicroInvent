package com.microinvent.sales.web.internal;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.sales.service.DebtService;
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

/** API nội bộ cho report-service: tổng hợp công nợ phải thu (báo cáo công nợ #67, dashboard). */
@Tag(name = "Internal – công nợ")
@RestController
@RequestMapping("/internal/debts")
@Validated
public class InternalDebtController {

    private final DebtService debts;

    public InternalDebtController(DebtService debts) {
        this.debts = debts;
    }

    @Operation(summary = "Tổng phải thu theo phạm vi kho (warehouseIds bỏ trống = mọi kho), khách nợ nhiều nhất, "
            + "phiếu quá hạn lâu nhất")
    @GetMapping("/receivable-summary")
    public ApiResponse<DebtService.ReceivableSummary> receivableSummary(
            @RequestParam(required = false) List<Integer> warehouseIds,
            @RequestParam(required = false) @Min(1) @Max(3650) Integer overdueDays,
            @RequestParam(defaultValue = "20") @Min(1) @Max(500) int limit) {
        return ApiResponse.ok(debts.receivableSummary(warehouseIds, overdueDays, limit));
    }
}
