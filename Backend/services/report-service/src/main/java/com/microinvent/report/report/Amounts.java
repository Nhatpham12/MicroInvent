package com.microinvent.report.report;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Số liệu tiền của một dòng báo cáo doanh thu / lợi nhuận.
 *
 * @param profit doanh thu − giá vốn
 * @param margin tỷ suất lợi nhuận % trên doanh thu (null khi doanh thu = 0)
 */
public record Amounts(long qty, BigDecimal revenue, BigDecimal cost, BigDecimal profit, BigDecimal margin) {

    public static final Amounts ZERO = of(0, BigDecimal.ZERO, BigDecimal.ZERO);

    public static Amounts of(long qty, BigDecimal revenue, BigDecimal cost) {
        BigDecimal profit = revenue.subtract(cost);
        BigDecimal margin = revenue.signum() == 0 ? null
                : profit.multiply(BigDecimal.valueOf(100)).divide(revenue, 2, RoundingMode.HALF_UP);
        return new Amounts(qty, revenue, cost, profit, margin);
    }

    public Amounts plus(long q, BigDecimal r, BigDecimal c) {
        return of(qty + q, revenue.add(r), cost.add(c));
    }

    public Amounts plus(Amounts o) {
        return plus(o.qty, o.revenue, o.cost);
    }
}
