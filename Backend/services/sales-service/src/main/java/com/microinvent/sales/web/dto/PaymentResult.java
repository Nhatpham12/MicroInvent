package com.microinvent.sales.web.dto;

import com.microinvent.sales.domain.Payment;
import java.math.BigDecimal;

/**
 * Kết quả ghi thanh toán: dòng vừa ghi + tình trạng chứng từ sau khi ghi.
 *
 * @param depositRemaining tiền cọc còn trừ được (phiếu bán); phiếu nhập luôn 0
 */
public record PaymentResult(PaymentResponse payment, Document document) {

    public record Document(Payment.RefType refType, Integer refId, String code, Integer warehouseId,
            BigDecimal totalAmount, BigDecimal paidAmount, BigDecimal outstanding, String paymentStatus,
            BigDecimal depositRemaining) {
    }
}
