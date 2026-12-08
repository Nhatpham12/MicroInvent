package com.microinvent.report.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.report.report.NameLookup;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class AuditLogQueryServiceTest {

    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    NameLookup names = mock(NameLookup.class);
    AuditLogQueryService service = new AuditLogQueryService(jdbc, new ObjectMapper(), names);

    @AfterEach
    void clear() {
        UserContextHolder.clear();
    }

    static AuditLogQueryService.Filter filter(List<Integer> wh) {
        return new AuditLogQueryService.Filter(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), null, "ng_",
                wh, null, "update", "product", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void managerSeesOnlyAssignedWarehousesWithFiltersAndPaging() {
        UserContextHolder.set(new UserContext(2L, "ql", Set.of("MANAGER"), Set.of(3L, 1L), false, null));
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(45L);
        when(names.warehouses()).thenReturn(Map.of());

        var page = service.search(filter(null), 2, 20, null);

        assertThat(page.totalElements()).isEqualTo(45);
        assertThat(page.totalPages()).isEqualTo(3);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), args.capture());
        assertThat(sql.getValue()).contains("warehouse_id IN (?,?)").contains("created_at >= ?")
                .contains("created_at < ?").contains("username LIKE ? ESCAPE '!'").contains("action = ?")
                .contains("entity = ?").contains("ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?");
        assertThat(args.getValue()).containsExactly(1, 3, Timestamp.valueOf("2026-11-01 00:00:00"),
                Timestamp.valueOf("2026-12-01 00:00:00"), "ng!_%", "UPDATE", "PRODUCT", 20, 40);
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminWithoutWarehouseFilterSeesEverything() {
        UserContextHolder.set(new UserContext(1L, "admin", Set.of("ADMIN"), Set.of(), true, null));
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(0L);
        service.search(new AuditLogQueryService.Filter(null, null, null, null, null, null, null, null, null), 0, 500,
                "asc");
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), args.capture());
        assertThat(sql.getValue()).doesNotContain("warehouse_id IN").contains("ORDER BY created_at ASC");
        assertThat(args.getValue()).containsExactly(100, 0);
    }

    @Test
    void forbiddenWarehouseAndBadInputs() {
        UserContextHolder.set(new UserContext(2L, "ql", Set.of("MANAGER"), Set.of(1L), false, null));
        assertThatThrownBy(() -> service.search(filter(List.of(2)), 0, 20, null)).extracting("code")
                .isEqualTo(ErrorCode.WAREHOUSE_FORBIDDEN);
        assertThatThrownBy(() -> service.search(filter(null), 0, 20, "up")).extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST);
        assertThatThrownBy(() -> service.search(new AuditLogQueryService.Filter(LocalDate.of(2026, 12, 2),
                LocalDate.of(2026, 12, 1), null, null, null, null, null, null, null), 0, 20, null))
                .extracting("code").isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void userWithoutWarehousesGetsEmptyPageWithoutQuery() {
        UserContextHolder.set(new UserContext(2L, "ql", Set.of("MANAGER"), Set.of(), false, null));
        assertThat(service.search(filter(null), 0, 20, null).content()).isEmpty();
        verify(jdbc, never()).queryForObject(anyString(), eq(Long.class), any(Object[].class));
    }
}
