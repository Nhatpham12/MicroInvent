package com.microinvent.rental.web.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.microinvent.rental.web.internal.InternalRentalReportController.Item;
import com.microinvent.rental.web.internal.InternalRentalReportController.ReturnState;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class InternalRentalReportControllerTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 10);

    @Test
    void stateReturnedNotReturnedOrOverdue() {
        List<Item> partly = List.of(item(2, 2), item(3, 1));
        List<Item> all = List.of(item(2, 2));
        assertThat(InternalRentalReportController.state("PARTIAL_RETURNED", partly, LocalDate.of(2026, 12, 9), TODAY))
                .isEqualTo(ReturnState.OVERDUE);
        assertThat(InternalRentalReportController.state("ACTIVE", partly, TODAY, TODAY))
                .isEqualTo(ReturnState.NOT_RETURNED);
        assertThat(InternalRentalReportController.state("ACTIVE", all, LocalDate.of(2026, 12, 1), TODAY))
                .isEqualTo(ReturnState.RETURNED);
        assertThat(InternalRentalReportController.state("RETURNED", List.of(), LocalDate.of(2026, 12, 1), TODAY))
                .isEqualTo(ReturnState.RETURNED);
    }

    @Test
    void outstandingIsRentPlusPenaltyMinusPaid() {
        Object[] h = {1, "PCT-2026-0001", "RENT", 1, 5, "An", LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 30),
            "OVERDUE", new BigDecimal("500000"), new BigDecimal("300000"), new BigDecimal("50000"),
            new BigDecimal("100000"), "PARTIAL"};

        InternalRentalReportController.Contract c = InternalRentalReportController.contract(h, List.of(item(1, 0)),
                TODAY);

        assertThat(c.state()).isEqualTo(ReturnState.OVERDUE);
        assertThat(c.overdueDays()).isEqualTo(10);
        assertThat(c.outstanding()).isEqualByComparingTo("250000");
    }

    private static Item item(int qty, int returned) {
        return new Item(7, "MAY-01", "Máy khoan", qty, returned, new BigDecimal("50000"));
    }
}
