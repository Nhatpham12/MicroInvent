package com.microinvent.procurement.web.internal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

/**
 * Tổng tiền đã trả NCC cho phiếu (giá trị tuyệt đối) và version tăng dần theo mỗi lần ghi thanh toán ở
 * sales-service: gửi lại nhiều lần vẫn đúng, bản cũ đến sau không ghi đè bản mới.
 */
public record PaymentSummaryRequest(
        @NotNull @DecimalMin("0") @Digits(integer = 16, fraction = 2, message = "Số tiền tối đa 16 chữ số, 2 số lẻ")
        BigDecimal paidAmount,
        @NotNull @Positive Long version) {
}
