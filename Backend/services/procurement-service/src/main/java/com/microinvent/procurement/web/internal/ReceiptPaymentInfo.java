package com.microinvent.procurement.web.internal;

import com.microinvent.procurement.domain.GoodsReceipt;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Thông tin phiếu nhập cho phần thanh toán / công nợ NCC của sales-service. */
public record ReceiptPaymentInfo(Integer id, String code, Integer warehouseId, String sourceType, Integer supplierId,
        String supplierCode, String supplierName, String status, LocalDateTime receiptDate, BigDecimal totalAmount,
        BigDecimal paidAmount, String paymentStatus, LocalDateTime createdAt) {

    public static ReceiptPaymentInfo of(GoodsReceipt r) {
        return of(r, r.getPaidAmount(), r.getPaymentStatus());
    }

    /** Như trên với số đã trả / trạng thái mới (vừa ghi bằng UPDATE riêng, entity chưa đổi). */
    public static ReceiptPaymentInfo of(GoodsReceipt r, BigDecimal paidAmount, GoodsReceipt.PaymentStatus status) {
        var snap = r.getPartnerSnapshot();
        return new ReceiptPaymentInfo(r.getId(), r.getCode(), r.getWarehouseId(), r.getSourceType().name(),
                r.getSupplierId(), text(snap == null ? null : snap.get("code")),
                text(snap == null ? null : snap.get("name")), r.getStatus().name(), r.getReceiptDate(),
                r.getTotalAmount(), paidAmount, status.name(), r.getCreatedAt());
    }

    private static String text(Object v) {
        return v == null ? null : v.toString();
    }
}
