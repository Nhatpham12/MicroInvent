package com.microinvent.inventory.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record TransferRejectRequest(@NotBlank(message = "Phải nhập lý do từ chối")
        @Size(max = 255, message = "Lý do tối đa 255 ký tự") String reason) {
}
