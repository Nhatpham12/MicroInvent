package com.microinvent.sales.web.dto;

import com.microinvent.sales.domain.SalesReturnItem;
import com.microinvent.sales.web.dto.ExportSlipRequest.Line;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Báo giá / lập phiếu đổi trả. {@code items}: hàng khách trả (theo dòng phiếu xuất gốc). {@code exchangeItems}: hàng
 * đổi lấy (bỏ trống = trả hàng); đơn giá bỏ trống = giá bán mặc định. Loại (trả / đổi ngang-cao hơn / đổi thấp hơn)
 * tự xác định theo giá trị hàng đổi so với hàng trả.
 */
public record SalesReturnRequest(@NotNull(message = "Thiếu phiếu xuất gốc") Integer exportSlipId,
        @NotNull(message = "Thiếu kho nhận trả") Integer returnWarehouseId,
        @Size(max = 255, message = "Lý do tối đa 255 ký tự") String reason,
        @NotEmpty(message = "Phải có ít nhất 1 dòng hàng trả") @Size(max = 200)
        List<@Valid @NotNull(message = "Dòng trống") ReturnLine> items,
        @Size(max = 200) List<@Valid @NotNull(message = "Dòng trống") Line> exchangeItems) {

    public record ReturnLine(@NotNull(message = "Thiếu exportItemId") Long exportItemId,
            @NotNull(message = "Thiếu số lượng") @Min(value = 1, message = "Số lượng phải >= 1") Integer qty,
            List<@NotBlank(message = "Serial trống") String> serials,
            SalesReturnItem.Condition condition) {
    }
}
