package com.microinvent.sales.web.dto;

import com.microinvent.sales.domain.SalesReturn;
import com.microinvent.sales.domain.SalesReturnItem;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Phiếu đổi trả (hoặc báo giá – id / code / status null). {@code refundAmount}: hoàn cho khách; {@code amountDue}: khách
 * trả thêm. Danh sách không kèm items.
 */
public record SalesReturnResponse(Integer id, String code, Integer exportSlipId, Integer returnWarehouseId,
        SalesReturn.Type returnType, int daysSinceDelivery, BigDecimal returnValue, BigDecimal exchangeValue,
        BigDecimal feeRate, BigDecimal feeAmount, BigDecimal refundAmount, BigDecimal amountDue,
        Integer newExportSlipId, SalesReturn.Status status, String reason, Integer createdBy, Integer completedBy,
        LocalDateTime completedAt, LocalDateTime createdAt, List<ReturnItemView> items) {

    public record ReturnItemView(Long id, Long exportItemId, Integer productId, int qty, BigDecimal unitPrice,
            List<String> serials, SalesReturnItem.Condition condition) {

        static ReturnItemView of(SalesReturnItem i) {
            return new ReturnItemView(i.getId(), i.getExportItemId(), i.getProductId(), i.getQty(), i.getUnitPrice(),
                    i.getSerials() == null ? List.of() : i.getSerials(), i.getItemCondition());
        }
    }

    public static SalesReturnResponse of(SalesReturn r, boolean withLines) {
        return new SalesReturnResponse(r.getId(), r.getCode(), r.getExportSlipId(), r.getReturnWarehouseId(),
                r.getReturnType(), r.getDaysSinceDelivery(), r.getReturnValue(), r.getExchangeValue(), r.getFeeRate(),
                r.getFeeAmount(), r.getRefundAmount(), r.getAmountDue(), r.getNewExportSlipId(), r.getStatus(),
                r.getReason(), r.getCreatedBy(), r.getCompletedBy(), r.getCompletedAt(), r.getCreatedAt(),
                withLines ? r.getItems().stream().map(ReturnItemView::of).toList() : null);
    }
}
