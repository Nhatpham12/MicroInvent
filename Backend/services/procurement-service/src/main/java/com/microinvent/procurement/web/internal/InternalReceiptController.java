package com.microinvent.procurement.web.internal;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.procurement.service.ReceiptPaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Chỉ cho service khác gọi (X-Internal-Key) – sales-service dùng cho thanh toán / công nợ NCC. */
@Tag(name = "Nội bộ – phiếu nhập")
@RestController
@RequestMapping("/internal/receipts")
public class InternalReceiptController {

    private final ReceiptPaymentService service;

    public InternalReceiptController(ReceiptPaymentService service) {
        this.service = service;
    }

    @Operation(summary = "Thông tin phiếu nhập cho thanh toán (kho, NCC, trạng thái, tổng tiền)")
    @GetMapping("/{id}/payment-info")
    public ApiResponse<ReceiptPaymentInfo> info(@PathVariable Integer id) {
        return ApiResponse.ok(service.info(id));
    }

    @Operation(summary = "Phiếu nhập NCC đã xác nhận (nguồn công nợ phải trả), lọc NCC / kho")
    @GetMapping("/payables")
    public ApiResponse<List<ReceiptPaymentInfo>> payables(@RequestParam(required = false) Integer supplierId,
            @RequestParam(required = false) Integer warehouseId) {
        return ApiResponse.ok(service.payables(supplierId, warehouseId));
    }

    @Operation(summary = "Đồng bộ tổng tiền đã trả NCC (giá trị tuyệt đối + version) → paid_amount, payment_status")
    @PutMapping("/{id}/payment-summary")
    public ApiResponse<ReceiptPaymentInfo> updatePaid(@PathVariable Integer id,
            @Valid @RequestBody PaymentSummaryRequest req) {
        return ApiResponse.ok(service.updatePaid(id, req.paidAmount(), req.version()));
    }
}
