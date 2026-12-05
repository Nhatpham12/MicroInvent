package com.microinvent.sales.web.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** Công nợ phải trả một NCC (#58) – cộng các phiếu nhập đã xác nhận còn nợ. */
public record SupplierDebtResponse(Integer supplierId, String supplierCode, String supplierName, int receiptCount,
        BigDecimal totalAmount, BigDecimal paidAmount, BigDecimal outstanding, LocalDateTime oldestReceiptDate,
        List<Receipt> receipts) {

    public record Receipt(Integer id, String code, Integer warehouseId, LocalDateTime receiptDate,
            BigDecimal totalAmount, BigDecimal paidAmount, BigDecimal outstanding) {
    }
}
