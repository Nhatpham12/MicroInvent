package com.microinvent.inventory.web.dto;

import com.microinvent.inventory.domain.StockTransfer;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/** Thông tin vận chuyển khi xuất hàng (body không bắt buộc). */
public record TransferShipRequest(StockTransfer.ShippingMethod shippingMethod,
        @Size(max = 100, message = "Mã vận đơn tối đa 100 ký tự") String trackingNo,
        @DecimalMin(value = "0", message = "Phí vận chuyển không được âm") BigDecimal shippingCost,
        LocalDate expectedDate) {
}
