package com.microinvent.inventory.web.dto;

import com.microinvent.inventory.domain.StockTransfer;
import com.microinvent.inventory.domain.StockTransferItem;
import com.microinvent.inventory.domain.TransferDiscrepancy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Phiếu chuyển kho; chi tiết kèm dòng hàng và sai lệch (danh sách thì không, items / discrepancies = null). */
public record TransferView(Integer id, String code, Integer fromWarehouseId, String fromWarehouseName,
        Integer toWarehouseId, String toWarehouseName, StockTransfer.Status status, boolean overdue,
        Integer createdBy, Integer approvedBy, Integer shippedBy, Integer receivedBy, LocalDateTime shippedAt,
        LocalDate expectedDate, LocalDateTime receivedAt, StockTransfer.ShippingMethod shippingMethod,
        String trackingNo, BigDecimal shippingCost, BigDecimal totalValue, String reason, String rejectReason,
        String note, LocalDateTime createdAt, LocalDateTime updatedAt, List<Item> items,
        List<Discrepancy> discrepancies) {

    public record Item(Long id, Integer productId, Map<String, Object> productSnapshot, int qtySent,
            BigDecimal unitCost, Integer qtyReceived, int qtyDamaged, List<String> serialsSent,
            List<String> serialsReceived, List<String> serialsDamaged, String conditionNote) {

        static Item of(StockTransferItem i) {
            return new Item(i.getId(), i.getProductId(), i.getProductSnapshot(), i.getQtySent(), i.getUnitCost(),
                    i.getQtyReceived(), i.getQtyDamaged(), nz(i.getSerialsSent()), nz(i.getSerialsReceived()),
                    nz(i.getSerialsDamaged()), i.getConditionNote());
        }
    }

    /** {@code qtyDiff}: thiếu / hỏng là số âm, thừa là số dương. */
    public record Discrepancy(Integer id, Long itemId, Integer productId, int qtyDiff,
            TransferDiscrepancy.Type diffType, TransferDiscrepancy.Resolution resolution, Integer resolvedBy,
            LocalDateTime resolvedAt, String note) {

        static Discrepancy of(TransferDiscrepancy d) {
            return new Discrepancy(d.getId(), d.getItem().getId(), d.getItem().getProductId(), d.getQtyDiff(),
                    d.getDiffType(), d.getResolution(), d.getResolvedBy(), d.getResolvedAt(), d.getNote());
        }
    }

    public static TransferView of(StockTransfer t, Map<Integer, String> warehouseNames, boolean overdue,
            boolean withLines) {
        return new TransferView(t.getId(), t.getCode(), t.getFromWarehouseId(),
                warehouseNames.get(t.getFromWarehouseId()), t.getToWarehouseId(),
                warehouseNames.get(t.getToWarehouseId()), t.getStatus(), overdue, t.getCreatedBy(),
                t.getApprovedBy(), t.getShippedBy(), t.getReceivedBy(), t.getShippedAt(), t.getExpectedDate(),
                t.getReceivedAt(), t.getShippingMethod(), t.getTrackingNo(), t.getShippingCost(), t.getTotalValue(),
                t.getReason(), t.getRejectReason(), t.getNote(), t.getCreatedAt(), t.getUpdatedAt(),
                withLines ? t.getItems().stream().map(Item::of).toList() : null,
                withLines ? t.getDiscrepancies().stream().map(Discrepancy::of).toList() : null);
    }

    private static List<String> nz(List<String> list) {
        return list == null ? List.of() : list;
    }
}
