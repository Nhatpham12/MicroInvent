package com.microinvent.sales.web;

import com.microinvent.common.security.RequireRoles;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.common.web.PageResponse;
import com.microinvent.sales.service.DebtService;
import com.microinvent.sales.web.dto.CustomerDebtResponse;
import com.microinvent.sales.web.dto.OverdueDebtResponse;
import com.microinvent.sales.web.dto.SupplierDebtResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Công nợ (SRS 3.7.4) – sheet API Nhật #56–58. */
@Tag(name = "Công nợ")
@RestController
@RequestMapping("/api/v1/debts")
@RequireRoles({"ADMIN", "ACCOUNTANT", "MANAGER"})
@Validated
public class DebtController {

    private final DebtService service;

    public DebtController(DebtService service) {
        this.service = service;
    }

    @Operation(summary = "Công nợ theo khách hàng (phiếu bán đã xuất còn nợ, đã trừ cọc), nợ nhiều nhất trước")
    @GetMapping("/customers")
    public ApiResponse<PageResponse<CustomerDebtResponse>> customers(
            @RequestParam(required = false) Integer warehouseId, @RequestParam(required = false) Integer customerId,
            @RequestParam(required = false) String q, @RequestParam(defaultValue = "false") boolean overdueOnly,
            @RequestParam(defaultValue = "" + DebtService.DEFAULT_OVERDUE_DAYS) @Min(1) @Max(3650) int overdueDays,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(service.customers(warehouseId, customerId, q, overdueOnly, overdueDays, page, size));
    }

    @Operation(summary = "Phiếu bán nợ quá hạn (quá hạn ghi trên phiếu, hoặc ≥ overdueDays ngày kể từ ngày xuất)")
    @GetMapping("/overdue")
    public ApiResponse<PageResponse<OverdueDebtResponse>> overdue(@RequestParam(required = false) Integer warehouseId,
            @RequestParam(required = false) Integer customerId,
            @RequestParam(defaultValue = "" + DebtService.DEFAULT_OVERDUE_DAYS) @Min(1) @Max(3650) int overdueDays,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(service.overdue(warehouseId, customerId, overdueDays, page, size));
    }

    @Operation(summary = "Công nợ phải trả NCC (phiếu nhập đã xác nhận còn nợ), kèm danh sách phiếu")
    @GetMapping("/suppliers")
    public ApiResponse<PageResponse<SupplierDebtResponse>> suppliers(
            @RequestParam(required = false) Integer warehouseId, @RequestParam(required = false) Integer supplierId,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(service.suppliers(warehouseId, supplierId, q, page, size));
    }
}
