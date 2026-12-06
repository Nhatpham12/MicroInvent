package com.microinvent.inventory.web.dto;

import com.microinvent.inventory.domain.TransferDiscrepancy;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Xử lý 1 sai lệch. Thiếu (MISSING): RESEND (phần thiếu giao bổ sung tới kho đích) / LOSS (ghi nhận mất) /
 * RETURN_TO_SOURCE (phần thiếu quay về kho nguồn). Hỏng (DAMAGED): LOSS (ghi nhận hỏng, giữ ở kho đích) /
 * RETURN_TO_SOURCE (gửi hàng hỏng về kho nguồn). Thừa (EXCESS): RETURN_TO_SOURCE (trả hàng thừa, không đổi tồn).
 */
public record TransferResolveRequest(@NotNull(message = "Thiếu cách xử lý") TransferDiscrepancy.Resolution resolution,
        @Size(max = 255, message = "Ghi chú tối đa 255 ký tự") String note) {
}
