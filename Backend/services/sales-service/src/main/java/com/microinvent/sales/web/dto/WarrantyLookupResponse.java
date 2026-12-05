package com.microinvent.sales.web.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Tra cứu bảo hành (#55) theo serial hoặc mã sản phẩm: các lần bán (phiếu, khách, kho xuất, hạn bảo hành) và
 * vị trí hiện tại của serial theo inventory-service.
 */
public record WarrantyLookupResponse(String serial, String productCode, LocalDate checkedOn, List<Sale> sales,
        CurrentLocation current) {

    /**
     * @param inWarranty null = sản phẩm không có bảo hành
     * @param daysLeft số ngày bảo hành còn lại (âm = đã hết hạn bao nhiêu ngày)
     */
    public record Sale(Integer slipId, String slipCode, LocalDateTime exportDate, Integer exportWarehouseId,
            Integer customerId, String customerCode, String customerName, String customerPhone, Integer productId,
            String productCode, String productName, int qty, List<String> serials, Integer warrantyMonths,
            LocalDate warrantyUntil, Boolean inWarranty, Long daysLeft) {
    }

    /**
     * Vị trí serial hiện tại. available = false khi inventory-service không trả lời (vẫn trả kết quả bán hàng).
     *
     * @param status IN_STOCK, IN_TRANSIT, RENTED, SOLD… theo inventory-service
     */
    public record CurrentLocation(boolean available, boolean found, String status, Integer warehouseId,
            Integer lastWarehouseId, String currentRefType, Integer currentRefId) {

        public static final CurrentLocation UNAVAILABLE = new CurrentLocation(false, false, null, null, null, null,
                null);
        public static final CurrentLocation NOT_FOUND = new CurrentLocation(true, false, null, null, null, null, null);
    }
}
