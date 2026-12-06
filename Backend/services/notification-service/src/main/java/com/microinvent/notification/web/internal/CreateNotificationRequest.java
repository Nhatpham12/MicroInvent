package com.microinvent.notification.web.internal;

import com.microinvent.notification.domain.Notification;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Service khác (report, inventory, sales...) tạo cảnh báo. Người nhận: userIds (không rỗng), hoặc không gửi trường
 * userIds mà gửi warehouseId để gửi cho mọi người dùng của kho (lọc thêm theo roles, ví dụ ["MANAGER","STOREKEEPER"]).
 * {@code dedupeKey} (tùy chọn): gửi lại cùng khóa thì người đã nhận không bị tạo thêm cảnh báo.
 */
public record CreateNotificationRequest(
        @Size(max = 500) List<@NotNull Integer> userIds,
        @Positive(message = "Mã kho không hợp lệ") Integer warehouseId,
        @NotNull(message = "Thiếu loại cảnh báo") Notification.Type type,
        @NotBlank(message = "Thiếu tiêu đề") @Size(max = 255) String title,
        @Size(max = 5000) String message,
        @Size(max = 30) String refType,
        Integer refId,
        @Size(max = 10) List<@NotBlank String> roles,
        @Size(max = 190) String dedupeKey) {
}
