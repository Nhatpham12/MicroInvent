package com.microinvent.inventory.web.dto;

import com.microinvent.inventory.domain.StockMovement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.List;

/**
 * Nhận lại hàng đã rời kho theo chứng từ gốc, tại kho bất kỳ (SRS 3.5 trả hàng thuê – 8.5#7, SRS 3.8 đổi trả):
 * <ul>
 * <li>{@code refType = RENTAL_RETURN}: chứng từ gốc là phiếu thuê ({@code sourceRefId}), giảm qty_rented_loaned ở kho đã
 * cho thuê ({@code originWarehouseId}); serial phải đang RENTED / LOANED theo phiếu thuê đó.</li>
 * <li>{@code refType = SALES_RETURN}: chứng từ gốc là phiếu xuất bán; serial phải đang SOLD theo phiếu xuất đó.</li>
 * </ul>
 * Cộng tồn kho nhận trả ({@code warehouseId}); hàng hỏng vào qty_damaged. {@code refId} = id phiếu trả / đổi trả.
 */
public record StockReturnInRequest(@NotNull(message = "Thiếu refType") StockMovement.RefType refType,
        @NotNull(message = "Thiếu kho nhận trả") Integer warehouseId,
        Integer originWarehouseId,
        @NotNull(message = "Thiếu sourceRefId") Integer sourceRefId,
        @NotNull(message = "Thiếu refId") Integer refId,
        @NotNull(message = "Thiếu userId") Integer userId,
        @NotEmpty(message = "Danh sách trống") List<@Valid @NotNull(message = "Dòng trống") Line> lines) {

    public record Line(@NotNull(message = "Thiếu productId") Integer productId,
            @NotNull(message = "Thiếu qty") @Min(value = 1, message = "Số lượng phải >= 1") Integer qty,
            List<@NotBlank(message = "Serial trống") String> serials,
            StockReceiveRequest.Condition condition,
            @DecimalMin(value = "0", message = "Giá vốn không được âm") BigDecimal unitCost) {
    }
}
