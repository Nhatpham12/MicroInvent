package com.microinvent.report.export;

import java.time.LocalDate;
import java.util.List;

/**
 * Tham số của job xuất – cùng tên với query param của API báo cáo tương ứng (#62–69). Trường không dùng cho loại
 * báo cáo đã chọn thì bỏ qua; trường lạ → 400 (tránh FE gõ sai tên mà vẫn ra file sai bộ lọc).
 */
public record ExportParams(LocalDate date, LocalDate from, LocalDate to, List<Integer> warehouseIds,
        Integer groupId, Integer productId, String groupBy, Boolean hideZero, String importBy, String exportBy,
        String period, String by, Integer limit, String state, String rentalType, Integer overdueDays,
        Integer fromWarehouseId, Integer toWarehouseId, List<String> statuses) {

    public static final ExportParams EMPTY = new ExportParams(null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null);

    int limitOr(int def, int max) {
        int v = limit == null ? def : limit;
        return Math.max(1, Math.min(v, max));
    }
}
