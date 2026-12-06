package com.microinvent.common.alert;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/**
 * Một cảnh báo mà service nguồn (inventory, sales, procurement, rental) phát hiện, trả cho report-service qua
 * {@code GET /internal/alerts}. report-service chống gửi trùng theo {@link #key()} rồi tạo thông báo cho người dùng
 * của {@code warehouseId} (lọc theo {@code roles}) qua notification-service (T35).
 *
 * @param type      tên loại cảnh báo của notification-service (LOW_STOCK, HOLD_EXPIRING, DEBT_OVERDUE...)
 * @param refType   loại chứng từ / đối tượng (PRODUCT, HOLD, TRANSFER, EXPORT_SLIP, RECEIPT, RENTAL)
 * @param productId sản phẩm liên quan (nếu có): report-service thay {@value #PRODUCT_PLACEHOLDER} trong title /
 *                  message bằng tên sản phẩm lấy từ catalog-service
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AlertCandidate(String type, Integer warehouseId, String refType, Integer refId, Integer productId,
        String title, String message, List<String> roles) {

    public static final String PRODUCT_PLACEHOLDER = "{product}";

    /** Khóa chống trùng: cùng loại + kho + đối tượng thì chỉ là một cảnh báo. */
    public String key() {
        return type + ":" + warehouseId + ":" + refType + ":" + refId;
    }
}
