package com.microinvent.inventory.web.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;

/** Tạo / sửa phiếu chuyển nháp. Sản phẩm quản lý serial: phải chỉ đúng serial chuyển (số serial = qtySent). */
public record TransferRequest(@NotNull(message = "Thiếu kho nguồn") Integer fromWarehouseId,
        @NotNull(message = "Thiếu kho đích") Integer toWarehouseId,
        LocalDate expectedDate,
        @Size(max = 255, message = "Lý do tối đa 255 ký tự") String reason,
        @Size(max = 2000, message = "Ghi chú tối đa 2000 ký tự") String note,
        @NotEmpty(message = "Phiếu phải có ít nhất 1 dòng") @Size(max = 200, message = "Tối đa 200 dòng")
        List<@Valid @NotNull(message = "Dòng trống") Line> items) {

    public record Line(@NotNull(message = "Thiếu productId") Integer productId,
            @NotNull(message = "Thiếu số lượng") @Min(value = 1, message = "Số lượng phải >= 1") Integer qtySent,
            List<@NotBlank(message = "Serial trống") String> serialsSent) {
    }
}
