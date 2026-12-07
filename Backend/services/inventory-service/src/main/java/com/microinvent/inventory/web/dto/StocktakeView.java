package com.microinvent.inventory.web.dto;

import com.microinvent.inventory.domain.Stocktake;
import com.microinvent.inventory.domain.StocktakeItem;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Phiếu kiểm kê; chi tiết kèm dòng (danh sách thì {@code items} = null). Đếm nhanh: {@code totalLines} dòng,
 * {@code countedLines} dòng đã đếm, {@code diffLines} dòng lệch.
 */
public record StocktakeView(Integer id, String code, Integer warehouseId, String warehouseName,
        Stocktake.Status status, boolean lockTransactions, Integer createdBy, Integer approvedBy,
        LocalDateTime startedAt, LocalDateTime completedAt, String note, LocalDateTime createdAt,
        LocalDateTime updatedAt, int totalLines, int countedLines, int diffLines, List<Item> items) {

    /**
     * {@code systemQty}: tồn thực lúc lập phiếu, ghi lại theo tồn lúc đếm ({@code countedAt}).
     * {@code diffQty} = actualQty − systemQty (null khi chưa đếm). {@code adjustedQty}: số tồn thực đã cộng / trừ lúc
     * duyệt. {@code serialsMissing} / {@code serialsFound}: serial ghi nhận mất / tìm lại lúc duyệt.
     */
    public record Item(Long id, Integer productId, Map<String, Object> productSnapshot, boolean hasSerial,
            int systemQty, Integer actualQty, LocalDateTime countedAt, Integer diffQty, Integer adjustedQty,
            List<String> scannedSerials, List<String> serialsMissing, List<String> serialsFound, String note) {

        static Item of(StocktakeItem i) {
            return new Item(i.getId(), i.getProductId(), i.getProductSnapshot(), i.isHasSerial(), i.getSystemQty(),
                    i.getActualQty(), i.getCountedAt(), i.diffQty(), i.getAdjustedQty(), nz(i.getScannedSerials()),
                    nz(i.getSerialsMissing()), nz(i.getSerialsFound()), i.getNote());
        }
    }

    public static StocktakeView of(Stocktake s, String warehouseName, boolean withLines) {
        int counted = 0;
        int diff = 0;
        for (StocktakeItem i : s.getItems()) {
            if (i.getActualQty() != null) {
                counted++;
                if (i.diffQty() != 0) {
                    diff++;
                }
            }
        }
        return new StocktakeView(s.getId(), s.getCode(), s.getWarehouseId(), warehouseName, s.getStatus(),
                s.isLockTransactions(), s.getCreatedBy(), s.getApprovedBy(), s.getStartedAt(), s.getCompletedAt(),
                s.getNote(), s.getCreatedAt(), s.getUpdatedAt(), s.getItems().size(), counted, diff,
                withLines ? s.getItems().stream().map(Item::of).toList() : null);
    }

    private static List<String> nz(List<String> list) {
        return list == null ? List.of() : list;
    }
}
