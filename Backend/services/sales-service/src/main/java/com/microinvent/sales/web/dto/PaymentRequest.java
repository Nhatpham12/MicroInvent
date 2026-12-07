package com.microinvent.sales.web.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.microinvent.sales.domain.Payment;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Ghi nhận thanh toán (#59). Phiếu bán (EXPORT_SLIP): IN = khách trả (CASH, BANK_TRANSFER, DEPOSIT_DEDUCT = trừ
 * cọc), OUT = hoàn tiền khách (CASH, BANK_TRANSFER) hoặc trả lại vào cọc (DEPOSIT_DEDUCT). Phiếu nhập (RECEIPT):
 * OUT = trả NCC, IN = NCC hoàn tiền. Phiếu đổi trả (SALES_RETURN): chỉ OUT = hoàn tiền cho khách (CASH, BANK_TRANSFER),
 * tổng ≤ refundAmount. paidAt bỏ trống = bây giờ; không ghi múi giờ = giờ Việt Nam.
 */
public record PaymentRequest(
        @NotNull(message = "Thiếu loại chứng từ") Payment.RefType refType,
        @NotNull(message = "Thiếu chứng từ") @Positive Integer refId,
        @NotNull(message = "Thiếu chiều thu/chi") Payment.Direction direction,
        @NotNull(message = "Thiếu số tiền") @DecimalMin(value = "0.01", message = "Số tiền phải lớn hơn 0")
        @Digits(integer = 16, fraction = 2, message = "Số tiền tối đa 16 chữ số, 2 số lẻ") BigDecimal amount,
        @NotNull(message = "Thiếu hình thức") Payment.Method method,
        @Size(max = 100) String bankRef,
        @JsonDeserialize(using = VietnamLocalDateTimeDeserializer.class) LocalDateTime paidAt,
        @Size(max = 255) String note) {
}
