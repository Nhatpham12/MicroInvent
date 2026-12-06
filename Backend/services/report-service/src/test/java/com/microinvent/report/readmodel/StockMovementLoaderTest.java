package com.microinvent.report.readmodel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.client.InventoryFeedClient;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class StockMovementLoaderTest {

    static final LocalDateTime T = LocalDateTime.of(2026, 12, 1, 10, 0);
    InventoryFeedClient inventory = mock(InventoryFeedClient.class);
    EtlCursorDao cursors = mock(EtlCursorDao.class);
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    StockMovementLoader loader = new StockMovementLoader(inventory, cursors, jdbc, Duration.ofMinutes(10), 2, 3);

    static InventoryFeedClient.Movement m(long id, LocalDateTime at, int qty) {
        return new InventoryFeedClient.Movement(id, 5, 1, null, "EXPORT", "EXPORT_SLIP", 3, qty,
                new BigDecimal("1000.50"), null, 1, at);
    }

    static ApiResponse<List<InventoryFeedClient.Movement>> page(InventoryFeedClient.Movement... rows) {
        return ApiResponse.ok(List.of(rows));
    }

    @BeforeEach
    void everyRowIsNew() {
        when(jdbc.batchUpdate(anyString(), anyList())).thenAnswer(inv -> {
            int[] r = new int[((List<?>) inv.getArgument(1)).size()];
            Arrays.fill(r, 1);
            return r;
        });
    }

    @Test
    void rescansOverlapWithoutMovingCursorBackThenContinuesFromCursor() {
        when(cursors.find("stock-movements")).thenReturn(Optional.of(new EtlCursorDao.Cursor(T, 40)));
        // quét lại (09:50, mốc]: gặp dòng sau mốc thì dừng
        when(inventory.movements("2026-12-01T09:50:00", 0, 2)).thenReturn(page(m(38, T.minusMinutes(1), -2),
                m(41, T, 1)));
        // đọc tiếp từ mốc (10:00, 40)
        when(inventory.movements("2026-12-01T10:00:00", 40, 2)).thenReturn(page(m(41, T, 1),
                m(42, T.plusSeconds(5), -1)));
        when(inventory.movements("2026-12-01T10:00:05", 42, 2)).thenReturn(page());

        assertThat(loader.loadForCurrentTenant()).isEqualTo(2); // 41, 42 sau mốc; 38 nhặt lại không tính
        verify(jdbc, org.mockito.Mockito.times(2)).batchUpdate(anyString(), anyList());
        verify(cursors).save("stock-movements", new EtlCursorDao.Cursor(T.plusSeconds(5), 42));
        verify(cursors, never()).save("stock-movements", new EtlCursorDao.Cursor(T.minusMinutes(1), 38));
    }

    @Test
    void manyRowsAtSameInstantStillAdvance() {
        // nhập hàng loạt: rất nhiều dòng cùng một giây, nhiều hơn số trang tối đa của 1 lượt quét lại
        when(cursors.find("stock-movements")).thenReturn(Optional.of(new EtlCursorDao.Cursor(T, 100)));
        when(inventory.movements("2026-12-01T09:50:00", 0, 2)).thenReturn(page(m(1, T, 1), m(2, T, 1)));
        when(inventory.movements("2026-12-01T10:00:00", 2, 2)).thenReturn(page(m(3, T, 1), m(4, T, 1)));
        when(inventory.movements("2026-12-01T10:00:00", 4, 2)).thenReturn(page(m(5, T, 1), m(6, T, 1)));
        when(inventory.movements("2026-12-01T10:00:00", 100, 2)).thenReturn(page(m(101, T, 1), m(102, T, 1)));
        when(inventory.movements("2026-12-01T10:00:00", 102, 2)).thenReturn(page(m(103, T, 1), m(104, T, 1)));
        when(inventory.movements("2026-12-01T10:00:00", 104, 2)).thenReturn(page(m(105, T, 1), m(106, T, 1)));

        loader.loadForCurrentTenant();

        // mốc lưu sau từng trang và đi tiếp, dù khoảng chồng lấn có nhiều dòng hơn giới hạn trang
        verify(cursors).save("stock-movements", new EtlCursorDao.Cursor(T, 102));
        verify(cursors).save("stock-movements", new EtlCursorDao.Cursor(T, 106));
    }

    @Test
    void failureMidRunKeepsProgress() {
        when(cursors.find("stock-movements")).thenReturn(Optional.empty());
        when(inventory.movements("2000-01-01T00:00:00", 0, 2)).thenReturn(page(m(1, T, 1), m(2, T, 1)));
        when(inventory.movements("2026-12-01T10:00:00", 2, 2)).thenThrow(new RuntimeException("inventory down"));

        assertThatThrownBy(() -> loader.loadForCurrentTenant()).hasMessage("inventory down");
        verify(cursors).save("stock-movements", new EtlCursorDao.Cursor(T, 2)); // lượt sau đọc tiếp từ đây
    }

    @Test
    void invalidRowsAreSkippedNotBlocking() {
        InventoryFeedClient.Movement bad = new InventoryFeedClient.Movement(7L, null, 1, null, "EXPORT", "X", 1, 1,
                null, null, 1, T);
        assertThat(StockMovementLoader.valid(bad)).isFalse();
        assertThat(loader.insertAll(List.of(bad))).isZero();
        verify(jdbc, never()).batchUpdate(anyString(), anyList());
    }

    @Test
    void valueUsesAbsoluteQuantityAndNoInsertIgnore() {
        loader.insertAll(List.of(m(1, LocalDateTime.of(2026, 12, 1, 8, 0), -3)));
        @SuppressWarnings({"unchecked", "rawtypes"})
        ArgumentCaptor<List<Object[]>> args = ArgumentCaptor.forClass((Class) List.class);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).batchUpdate(sql.capture(), args.capture());
        assertThat(sql.getValue()).doesNotContain("IGNORE").contains("ON DUPLICATE KEY UPDATE");
        Object[] row = args.getValue().get(0);
        assertThat(row[10]).isEqualTo(-3);
        assertThat(row[12]).isEqualTo(new BigDecimal("3001.50"));
    }

    @Test
    void emptyFeedKeepsCursor() {
        when(cursors.find("stock-movements")).thenReturn(Optional.empty());
        when(inventory.movements(anyString(), anyLong(), anyInt())).thenReturn(page());
        assertThat(loader.loadForCurrentTenant()).isZero();
        verify(inventory).movements("2000-01-01T00:00:00", 0, 2);
        verify(cursors, never()).save(any(), any());
    }
}
