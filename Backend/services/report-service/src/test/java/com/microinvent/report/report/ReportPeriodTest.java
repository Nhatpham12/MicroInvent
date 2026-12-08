package com.microinvent.report.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.microinvent.common.exception.BusinessException;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class ReportPeriodTest {

    static final LocalDate D = LocalDate.of(2026, 11, 29); // Chủ nhật

    @Test
    void startAndLabelOfEachPeriod() {
        assertThat(ReportPeriod.DAY.label(D)).isEqualTo("2026-11-29");
        assertThat(ReportPeriod.WEEK.start(D)).isEqualTo(LocalDate.of(2026, 11, 23));
        assertThat(ReportPeriod.WEEK.label(D)).isEqualTo("2026-W48");
        assertThat(ReportPeriod.MONTH.start(D)).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(ReportPeriod.QUARTER.start(D)).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(ReportPeriod.QUARTER.label(D)).isEqualTo("2026-Q4");
        assertThat(ReportPeriod.YEAR.label(D)).isEqualTo("2026");
        // tuần ISO của ngày đầu năm có thể thuộc năm trước
        assertThat(ReportPeriod.WEEK.label(LocalDate.of(2027, 1, 1))).isEqualTo("2026-W53");
    }

    @Test
    void defaultRanges() {
        assertThat(ReportPeriod.DAY.defaultFrom(D)).isEqualTo(LocalDate.of(2026, 10, 31));
        assertThat(ReportPeriod.MONTH.defaultFrom(D)).isEqualTo(LocalDate.of(2025, 12, 1));
        assertThat(ReportPeriod.QUARTER.defaultFrom(D)).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(ReportPeriod.YEAR.defaultFrom(D)).isEqualTo(LocalDate.of(2022, 1, 1));
    }

    @Test
    void parseIsCaseInsensitiveAndRejectsUnknown() {
        assertThat(ReportPeriod.parse("Month")).isEqualTo(ReportPeriod.MONTH);
        assertThat(ReportPeriod.parse(null)).isEqualTo(ReportPeriod.DAY);
        assertThatThrownBy(() -> ReportPeriod.parse("decade")).isInstanceOf(BusinessException.class);
    }

    @Test
    void dateRangeValidation() {
        assertThatThrownBy(() -> DateRange.of(D, D.minusDays(1), D, D)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> DateRange.of(D.minusYears(11), D, D, D)).isInstanceOf(BusinessException.class);
        assertThat(DateRange.of(null, null, D, D.minusDays(6))).isEqualTo(new DateRange(D.minusDays(6), D));
    }
}
