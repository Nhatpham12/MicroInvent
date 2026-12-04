package com.microinvent.report.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.BusinessException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ReportScopeTest {

    @AfterEach
    void clear() {
        UserContextHolder.clear();
    }

    @Test
    void assignedUserSeesOnlyAssignedWarehouses() {
        UserContextHolder.set(new UserContext(2L, "tk", Set.of("STOREKEEPER"), Set.of(1L, 3L), false, 1L));

        assertThat(ReportScope.of(null).list()).containsExactly(1, 3);
        assertThat(ReportScope.of(List.of(3)).list()).containsExactly(3);
        assertThatThrownBy(() -> ReportScope.of(List.of(1, 2))).isInstanceOf(BusinessException.class);
    }

    @Test
    void allWarehousesUserWithoutFilterIsUnfiltered() {
        UserContextHolder.set(new UserContext(1L, "admin", Set.of("ADMIN"), Set.of(), true, null));

        ReportScope s = ReportScope.of(List.of());
        assertThat(s.all()).isTrue();
        assertThat(s.list()).isNull();
        assertThat(s.contains(99)).isTrue();
        assertThat(ReportScope.of(List.of(2, 2, 5)).list()).containsExactly(2, 5);
    }

    @Test
    void userWithoutWarehouseGetsEmptyScope() {
        UserContextHolder.set(new UserContext(3L, "x", Set.of("SALES"), Set.of(), false, null));

        assertThat(ReportScope.of(null).isEmpty()).isTrue();
    }
}
