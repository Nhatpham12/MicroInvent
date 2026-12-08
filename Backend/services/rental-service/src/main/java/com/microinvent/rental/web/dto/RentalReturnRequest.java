package com.microinvent.rental.web.dto;

import com.microinvent.rental.domain.RentalReturnItem;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;

/**
 * Trả hàng thuê / mượn – một phần hoặc toàn bộ, tại kho bất kỳ (8.5#7). {@code returnDate} bỏ trống = hôm nay; không
 * được trước ngày bắt đầu thuê hay sau hôm nay. Hàng có serial: chỉ đúng serial trả (số serial = qty).
 */
public record RentalReturnRequest(@NotNull(message = "Thiếu kho nhận trả") Integer returnWarehouseId,
        LocalDate returnDate,
        @Size(max = 2000, message = "Ghi chú tối đa 2000 ký tự") String note,
        @NotEmpty(message = "Phải trả ít nhất 1 dòng") List<@Valid @NotNull(message = "Dòng trống") ReturnLine> items) {

    public record ReturnLine(@NotNull(message = "Thiếu rentalItemId") Long rentalItemId,
            @NotNull(message = "Thiếu số lượng") @Min(value = 1, message = "Số lượng phải >= 1") Integer qty,
            List<@NotBlank(message = "Serial trống") String> serials,
            RentalReturnItem.Condition condition) {
    }
}
