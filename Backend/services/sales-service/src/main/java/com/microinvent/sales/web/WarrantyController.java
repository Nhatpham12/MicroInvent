package com.microinvent.sales.web;

import com.microinvent.common.security.RequireRoles;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.sales.service.WarrantyService;
import com.microinvent.sales.web.dto.WarrantyLookupResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Tra cứu bảo hành (SRS 2.3.12) – sheet API Nhật #55; mọi vai trò đã đăng nhập. */
@Tag(name = "Bảo hành")
@RestController
@RequestMapping("/api/v1/warranty")
@RequireRoles
public class WarrantyController {

    private final WarrantyService service;

    public WarrantyController(WarrantyService service) {
        this.service = service;
    }

    @Operation(summary = "Tra bảo hành theo serial hoặc mã SP: phiếu bán, khách, hạn BH, kho xuất, vị trí hiện tại")
    @GetMapping("/lookup")
    public ApiResponse<WarrantyLookupResponse> lookup(@RequestParam(required = false) String serial,
            @RequestParam(required = false) String productCode) {
        return ApiResponse.ok(service.lookup(serial, productCode));
    }
}
