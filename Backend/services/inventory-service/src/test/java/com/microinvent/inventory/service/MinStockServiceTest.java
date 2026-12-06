package com.microinvent.inventory.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.inventory.client.CatalogMinStockClient;
import com.microinvent.inventory.repository.StockBalanceRepository;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class MinStockServiceTest {

    StockBalanceRepository balances = mock(StockBalanceRepository.class);
    CatalogMinStockClient catalog = mock(CatalogMinStockClient.class);
    AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-06T09:00:00Z"));
    Clock clock = new Clock() {
        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    };
    MinStockService service = new MinStockService(balances, catalog, clock);

    @Test
    void warehouseSettingFirstThenGeneralThreshold() {
        StockBalanceRepository.BelowMinRow own = belowMin(5, 2, 10, 3);
        when(balances.findBelowMin(true, List.of(-1))).thenReturn(List.of(own));
        when(catalog.minStock()).thenReturn(ApiResponse.ok(List.of(new CatalogMinStockClient.MinStock(7, 5),
                new CatalogMinStockClient.MinStock(8, 2), new CatalogMinStockClient.MinStock(9, null))));
        // SP 7 ở kho 1 khả dụng 4 < 5 → báo; SP 8 ở kho 1 khả dụng 2 = ngưỡng → không báo
        List<StockBalanceRepository.AvailableRow> rows = List.of(available(7, 1, 4), available(8, 1, 2));
        when(balances.findAvailableWithoutSetting(true, List.of(-1), List.of(7, 8))).thenReturn(rows);

        List<MinStockService.LowStockRow> out = service.belowMin(true, List.of(), service.thresholds());

        assertThat(out).containsExactly(new MinStockService.LowStockRow(7, 1, 5, 4, true),
                new MinStockService.LowStockRow(5, 2, 10, 3, false));
        assertThat(out.get(0).shortage()).isEqualTo(1);
    }

    @Test
    void catalogDownKeepsWarehouseThresholds() {
        StockBalanceRepository.BelowMinRow own = belowMin(5, 2, 10, 3);
        when(balances.findBelowMin(eq(false), any())).thenReturn(List.of(own));
        when(catalog.minStock()).thenThrow(new RuntimeException("catalog down"));

        MinStockService.Thresholds t = service.thresholds();
        assertThat(t.available()).isFalse();
        assertThat(service.belowMin(false, List.of(2), t)).extracting(MinStockService.LowStockRow::productId)
                .containsExactly(5);
        verify(balances, never()).findAvailableWithoutSetting(anyBoolean(), any(), any());
        // lượt quét cảnh báo: không được coi như không có cảnh báo theo ngưỡng chung
        assertThatThrownBy(service::requiredThresholds).extracting("code")
                .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
    }

    @Test
    void emptyCatalogResponseCountsAsUnavailable() {
        when(catalog.minStock()).thenReturn(ApiResponse.ok(null));
        assertThat(service.thresholds().available()).isFalse();
        assertThatThrownBy(service::requiredThresholds).isInstanceOf(BusinessException.class);
    }

    @Test
    void thresholdsAreCachedForTwoMinutes() {
        when(catalog.minStock()).thenReturn(ApiResponse.ok(List.of(new CatalogMinStockClient.MinStock(7, 5))));
        service.thresholds();
        now.set(now.get().plusSeconds(119));
        assertThat(service.thresholds().general()).containsEntry(7, 5);
        verify(catalog, times(1)).minStock();
        // hết hạn cache, catalog lỗi → không dùng bản cũ đã hết hạn
        now.set(now.get().plusSeconds(2));
        when(catalog.minStock()).thenThrow(new RuntimeException("down"));
        assertThat(service.thresholds().available()).isFalse();
    }

    @Test
    void noAssignedWarehouseReturnsNothing() {
        assertThat(service.belowMin(false, List.of(), MinStockService.Thresholds.UNAVAILABLE)).isEmpty();
        verify(balances, never()).findBelowMin(anyBoolean(), any());
    }

    private static StockBalanceRepository.BelowMinRow belowMin(int product, int warehouse, int min, int available) {
        StockBalanceRepository.BelowMinRow r = mock(StockBalanceRepository.BelowMinRow.class);
        when(r.getProductId()).thenReturn(product);
        when(r.getWarehouseId()).thenReturn(warehouse);
        when(r.getMinStock()).thenReturn(min);
        when(r.getAvailable()).thenReturn(available);
        return r;
    }

    private static StockBalanceRepository.AvailableRow available(int product, int warehouse, int available) {
        StockBalanceRepository.AvailableRow r = mock(StockBalanceRepository.AvailableRow.class);
        when(r.getProductId()).thenReturn(product);
        when(r.getWarehouseId()).thenReturn(warehouse);
        when(r.getAvailable()).thenReturn(available);
        return r;
    }
}
