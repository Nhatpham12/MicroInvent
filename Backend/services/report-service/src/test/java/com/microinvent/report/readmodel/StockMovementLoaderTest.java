package com.microinvent.report.readmodel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.client.InventoryFeedClient;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class StockMovementLoaderTest {

    InventoryFeedClient inventory = mock(InventoryFeedClient.class);
    EtlCursorDao cursors = mock(EtlCursorDao.class);
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    StockMovementLoader loader = new StockMovementLoader(inventory, cursors, jdbc, Duration.ofMinutes(10), 2, 5);

    static InventoryFeedClient.Movement m(long id, LocalDateTime at, int qty) {
        return new InventoryFeedClient.Movement(id, 5, 1, null, "EXPORT", "EXPORT_SLIP", 3, qty,
                new BigDecimal("1000.50"), null, 1, at);
    }

    @Test
    void readsFromCursorMinusOverlapPagesAndAdvancesCursor() {
        LocalDateTime t = LocalDateTime.of(2026, 12, 1, 10, 0);
        when(cursors.find("stock-movements")).thenReturn(Optional.of(new EtlCursorDao.Cursor(t, 40)));
        when(inventory.movements("2026-12-01T09:50:00", 0, 2))
                .thenReturn(ApiResponse.ok(List.of(m(38, t.minusMinutes(1), -2), m(41, t, 1))));
        when(inventory.movements("2026-12-01T10:00:00", 41, 2))
                .thenReturn(ApiResponse.ok(List.of(m(42, t.plusSeconds(5), -1))));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0, 1, 1);

        assertThat(loader.loadForCurrentTenant()).isEqualTo(2);
        verify(cursors).save("stock-movements", new EtlCursorDao.Cursor(t.plusSeconds(5), 42));
    }

    @Test
    void valueUsesAbsoluteQuantity() {
        loader.insert(m(1, LocalDateTime.of(2026, 12, 1, 8, 0), -3));
        verify(jdbc).update(contains("INSERT IGNORE INTO fact_stock_movements"), eq(1L), any(), eq(1), eq(5),
                eq(null), eq("EXPORT_SLIP"), eq(3), eq("EXPORT"), eq("EXPORT_SLIP"), eq(3), eq(-3),
                eq(new BigDecimal("1000.50")), eq(new BigDecimal("3001.50")));
    }

    @Test
    void emptyFeedKeepsCursor() {
        when(cursors.find("stock-movements")).thenReturn(Optional.empty());
        when(inventory.movements(anyString(), anyLong(), anyInt())).thenReturn(ApiResponse.ok(List.of()));
        assertThat(loader.loadForCurrentTenant()).isZero();
        verify(inventory).movements("2000-01-01T00:00:00", 0, 2);
        verify(cursors, never()).save(any(), any());
    }
}
