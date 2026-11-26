package com.microinvent.rental.web.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Sửa / gia hạn phiếu đang mở: hạn trả, tiền cọc, ghi chú (trường bỏ trống = giữ nguyên). Hàng đã rời kho nên không
 * sửa dòng hàng; cần đổi hàng thì trả rồi lập phiếu mới.
 */
public record RentalUpdateRequest(LocalDate dueDate,
        @DecimalMin(value = "0", message = "Tiền cọc không được âm") BigDecimal depositAmount,
        @Size(max = 2000, message = "Ghi chú tối đa 2000 ký tự") String note) {
}
