package com.microinvent.report.report;

import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** Khoảng ngày của báo cáo, gồm cả 2 đầu. Tối đa 10 năm để một truy vấn không quét cả bảng fact. */
public record DateRange(LocalDate from, LocalDate to) {

    static final long MAX_DAYS = 3660;

    public static DateRange of(LocalDate from, LocalDate to, LocalDate defaultTo, LocalDate defaultFrom) {
        LocalDate t = to == null ? defaultTo : to;
        LocalDate f = from == null ? defaultFrom : from;
        if (f.isAfter(t)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "from phải trước hoặc bằng to");
        }
        if (ChronoUnit.DAYS.between(f, t) > MAX_DAYS) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Khoảng ngày tối đa 10 năm");
        }
        return new DateRange(f, t);
    }
}
