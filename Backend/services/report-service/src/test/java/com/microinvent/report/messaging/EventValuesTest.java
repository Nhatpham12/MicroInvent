package com.microinvent.report.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class EventValuesTest {

    @Test
    void toIntAcceptsExactIntegersOnly() {
        assertThat(EventValues.toInt(7)).isEqualTo(7);
        assertThat(EventValues.toInt(7L)).isEqualTo(7);
        assertThat(EventValues.toInt("12")).isEqualTo(12);
        assertThat(EventValues.toInt(3.0)).isEqualTo(3);
        assertThat(EventValues.toInt(null)).isNull();
        for (Object bad : new Object[] {3_000_000_000L, 1.5, "abc", "1e400000000", "1e-400000000"}) {
            assertThatThrownBy(() -> EventValues.toInt(bad)).as("%s", bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    @Timeout(2)
    void moneyRejectsValuesOutsideDecimal18x2Quickly() {
        assertThat(EventValues.money("150000.5")).isEqualByComparingTo("150000.5");
        assertThat(EventValues.money(null)).isEqualByComparingTo("0");
        assertThat(EventValues.money("0e-400000000")).isEqualByComparingTo("0");
        assertThat(EventValues.money(new BigDecimal("9999999999999999.99"))).isNotNull();
        for (String bad : new String[] {"1e400000000", "1e-400000000", "12345678901234567", "1.1234567", "x"}) {
            assertThatThrownBy(() -> EventValues.money(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
