package com.microinvent.inventory.web.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Kho đích xác nhận nhận hàng – phải khai đủ mọi dòng của phiếu. {@code qtyReceived} gồm cả hàng hỏng; hàng có serial:
 * {@code serialsReceived} là các serial thực nhận (thuộc phiếu), {@code serialsDamaged} là các serial hỏng trong đó.
 */
public record TransferReceiveRequest(
        @NotEmpty(message = "Thiếu danh sách dòng nhận") List<@Valid @NotNull(message = "Dòng trống") Item> items) {

    public record Item(@NotNull(message = "Thiếu itemId") Long itemId,
            @NotNull(message = "Thiếu số lượng nhận") @Min(value = 0, message = "Số lượng nhận không được âm")
            Integer qtyReceived,
            @Min(value = 0, message = "Số lượng hỏng không được âm") Integer qtyDamaged,
            List<@NotBlank(message = "Serial trống") String> serialsReceived,
            List<@NotBlank(message = "Serial trống") String> serialsDamaged,
            @Size(max = 255, message = "Ghi chú tình trạng tối đa 255 ký tự") String conditionNote) {
    }
}
