package com.microinvent.report.report;

import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import java.time.LocalDate;
import java.util.List;

/**
 * Kiểm tham số báo cáo theo đúng quy tắc của API xem (#62–69), dùng ở chỗ không đi qua controller (job xuất file):
 * tham số sai phải báo 400 ngay khi tạo job, không đợi job chạy nền rồi FAILED.
 */
public final class ReportParamChecks {

    private ReportParamChecks() {
    }

    public static void groupBy(String v) {
        StockReportService.parse(v);
    }

    public static void period(String v) {
        ReportPeriod.parse(v);
    }

    public static void salesDim(String v) {
        ReportDao.SalesDim.parse(v, ReportDao.SalesDim.TOTAL);
    }

    public static void importDim(String v) {
        ReportDao.ImportDim.parse(v, ReportDao.ImportDim.SUPPLIER);
    }

    public static void rentalState(String v) {
        OperationsReportService.oneOf("state", OperationsReportService.upper(v),
                List.of("RETURNED", "NOT_RETURNED", "OVERDUE"));
    }

    public static void rentalType(String v) {
        OperationsReportService.oneOf("rentalType", OperationsReportService.upper(v), List.of("RENT", "LOAN"));
    }

    public static void transferStatuses(List<String> statuses) {
        if (statuses != null) {
            statuses.stream().map(OperationsReportService::upper).filter(java.util.Objects::nonNull)
                    .forEach(x -> OperationsReportService.oneOf("statuses", x,
                            OperationsReportService.TRANSFER_STATUSES));
        }
    }

    /** from ≤ to (to bỏ trống = hôm nay), khoảng tối đa 10 năm. */
    public static void dateRange(LocalDate from, LocalDate to, LocalDate today) {
        LocalDate t = to == null ? today : to;
        DateRange.of(from, t, t, from == null ? t : from);
    }

    /** Số nguyên trong [min, max] nếu có giá trị (giống @Min / @Max của controller). */
    public static void between(String name, Integer v, int min, int max) {
        if (v != null && (v < min || v > max)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, name + " phải từ " + min + " đến " + max);
        }
    }
}
