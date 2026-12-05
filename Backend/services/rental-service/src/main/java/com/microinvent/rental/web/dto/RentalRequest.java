package com.microinvent.rental.web.dto;

import com.microinvent.rental.domain.RentalContract;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Lập phiếu thuê / mượn. {@code dailyRate} bỏ trống = giá thuê/ngày mặc định của sản phẩm (hàng mượn luôn 0).
 * Sản phẩm có serial: chỉ đúng serial cho thuê (số serial = qty).
 */
public record RentalRequest(@NotNull(message = "Thiếu loại phiếu (RENT / LOAN)") RentalContract.Type rentalType,
        @NotNull(message = "Thiếu kho xuất") Integer warehouseId,
        @NotNull(message = "Thiếu khách hàng") Integer customerId,
        LocalDate startDate,
        @NotNull(message = "Thiếu hạn trả") LocalDate dueDate,
        @DecimalMin(value = "0", message = "Tiền cọc không được âm")
        @Digits(integer = 16, fraction = 2, message = "Tiền cọc tối đa 16 chữ số, 2 số lẻ") BigDecimal depositAmount,
        @Size(max = 2000, message = "Ghi chú tối đa 2000 ký tự") String note,
        @NotEmpty(message = "Phiếu phải có ít nhất 1 dòng") @Size(max = 200, message = "Tối đa 200 dòng")
        List<@Valid @NotNull(message = "Dòng trống") RentalLine> items) {

    public record RentalLine(@NotNull(message = "Thiếu productId") Integer productId,
            @NotNull(message = "Thiếu số lượng") @Min(value = 1, message = "Số lượng phải >= 1") Integer qty,
            @DecimalMin(value = "0", message = "Giá thuê không được âm")
            @Digits(integer = 16, fraction = 2, message = "Giá thuê tối đa 16 chữ số, 2 số lẻ") BigDecimal dailyRate,
            List<@NotBlank(message = "Serial trống") String> serials) {
    }
}
