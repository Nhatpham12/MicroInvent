package com.microinvent.report.report;

import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.IsoFields;
import java.util.Locale;

/** Kỳ gộp số liệu báo cáo doanh thu: ngày / tuần (ISO, bắt đầu thứ Hai) / tháng / quý / năm. */
public enum ReportPeriod {
    DAY, WEEK, MONTH, QUARTER, YEAR;

    public static ReportPeriod parse(String value) {
        if (value == null || value.isBlank()) {
            return DAY;
        }
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "period phải là day, week, month, quarter hoặc year");
        }
    }

    /** Ngày đầu kỳ chứa {@code d}. */
    public LocalDate start(LocalDate d) {
        return switch (this) {
            case DAY -> d;
            case WEEK -> d.with(DayOfWeek.MONDAY);
            case MONTH -> d.withDayOfMonth(1);
            case QUARTER -> LocalDate.of(d.getYear(), ((d.getMonthValue() - 1) / 3) * 3 + 1, 1);
            case YEAR -> d.withDayOfYear(1);
        };
    }

    /** Nhãn kỳ: 2026-11-29, 2026-W48, 2026-11, 2026-Q4, 2026. */
    public String label(LocalDate d) {
        return switch (this) {
            case DAY -> d.toString();
            case WEEK -> String.format("%d-W%02d", d.get(IsoFields.WEEK_BASED_YEAR),
                    d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
            case MONTH -> String.format("%d-%02d", d.getYear(), d.getMonthValue());
            case QUARTER -> d.getYear() + "-Q" + ((d.getMonthValue() - 1) / 3 + 1);
            case YEAR -> String.valueOf(d.getYear());
        };
    }

    /** Khoảng mặc định khi không truyền from: 30 ngày, 12 tuần, 12 tháng, 4 quý, 5 năm gần nhất. */
    public LocalDate defaultFrom(LocalDate to) {
        LocalDate s = start(to);
        return switch (this) {
            case DAY -> to.minusDays(29);
            case WEEK -> s.minusWeeks(11);
            case MONTH -> s.minusMonths(11);
            case QUARTER -> s.minusMonths(9);
            case YEAR -> s.minusYears(4);
        };
    }
}
