package com.microinvent.inventory.web.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Nhập số đếm cho các dòng của phiếu (chỉ các dòng gửi lên, gửi lại thì ghi đè). Hàng không serial: bắt buộc
 * {@code actualQty}. Hàng có serial: bắt buộc {@code scannedSerials} (danh sách rỗng = đếm được 0); số đếm là số serial,
 * gửi kèm {@code actualQty} thì phải bằng số serial.
 */
public record StocktakeItemsRequest(@NotEmpty(message = "Thiếu danh sách dòng đếm")
        @Size(max = 1000, message = "Tối đa 1000 dòng") List<@Valid @NotNull(message = "Dòng trống") Line> items) {

    public record Line(@NotNull(message = "Thiếu productId") Integer productId,
            @Min(value = 0, message = "Số đếm không được âm") @Max(value = 1_000_000, message = "Số đếm quá lớn")
            Integer actualQty,
            @Size(max = 10_000, message = "Tối đa 10000 serial mỗi dòng")
            List<@NotBlank(message = "Serial trống") @Size(max = 100, message = "Serial tối đa 100 ký tự") String>
            scannedSerials,
            @Size(max = 255, message = "Ghi chú tối đa 255 ký tự") String note) {
    }
}
