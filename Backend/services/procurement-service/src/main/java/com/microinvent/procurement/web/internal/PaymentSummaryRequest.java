package com.microinvent.procurement.web.internal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/** Tổng tiền đã trả NCC cho phiếu (giá trị tuyệt đối, gửi lại nhiều lần vẫn đúng). */
public record PaymentSummaryRequest(@NotNull @DecimalMin("0") BigDecimal paidAmount) {
}
