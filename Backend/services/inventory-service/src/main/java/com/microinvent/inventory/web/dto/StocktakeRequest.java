package com.microinvent.inventory.web.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Lập phiếu kiểm kê. {@code productIds} trống = toàn kho (mọi sản phẩm đang có tồn thực trong kho);
 * {@code lockTransactions} = khóa nhập / xuất / giữ / chuyển của kho tới khi duyệt hoặc hủy phiếu.
 */
public record StocktakeRequest(@NotNull(message = "Thiếu kho") Integer warehouseId,
        @Size(max = 1000, message = "Tối đa 1000 sản phẩm") List<@NotNull(message = "productId trống") Integer> productIds,
        Boolean lockTransactions,
        @Size(max = 2000, message = "Ghi chú tối đa 2000 ký tự") String note) {
}
