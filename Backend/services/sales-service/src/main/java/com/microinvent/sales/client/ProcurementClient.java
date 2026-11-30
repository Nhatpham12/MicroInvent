package com.microinvent.sales.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.microinvent.common.web.ApiResponse;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/** API nội bộ phiếu nhập của procurement-service – thanh toán / công nợ NCC (T34). */
@FeignClient(name = "procurement-service", contextId = "procurementClient",
        url = "${microinvent.clients.procurement-url:}", path = "/internal/receipts",
        configuration = DownstreamFeignConfig.class)
public interface ProcurementClient {

    @GetMapping("/{id}/payment-info")
    ApiResponse<ReceiptInfo> info(@PathVariable("id") Integer id);

    @GetMapping("/payables")
    ApiResponse<List<ReceiptInfo>> payables(@RequestParam(value = "supplierId", required = false) Integer supplierId,
            @RequestParam(value = "warehouseId", required = false) Integer warehouseId);

    @PutMapping("/{id}/payment-summary")
    ApiResponse<ReceiptInfo> updatePaid(@PathVariable("id") Integer id, @RequestBody PaidSummary body);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ReceiptInfo(Integer id, String code, Integer warehouseId, String sourceType, Integer supplierId,
            String supplierCode, String supplierName, String status, LocalDateTime receiptDate,
            BigDecimal totalAmount, BigDecimal paidAmount, String paymentStatus, LocalDateTime createdAt) {
    }

    /** Tổng đã trả (tính từ sổ payments lúc gửi) + version tăng dần: procurement bỏ qua bản cũ đến muộn. */
    record PaidSummary(BigDecimal paidAmount, long version) {
    }
}
