package com.microinvent.inventory.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.inventory.client.CatalogMinStockClient;
import com.microinvent.inventory.repository.StockBalanceRepository;
import java.util.List;
import org.junit.jupiter.api.Test;

class MinStockServiceTest {

    StockBalanceRepository balances = mock(StockBalanceRepository.class);
    CatalogMinStockClient catalog = mock(CatalogMinStockClient.class);
    MinStockService service = new MinStockService(balances, catalog);

    @Test
    void warehouseSettingFirstThenGeneralThreshold() {
        StockBalanceRepository.BelowMinRow own = belowMin(5, 2, 10, 3);
        when(balances.findBelowMin(true, List.of(-1))).thenReturn(List.of(own));
        when(catalog.minStock()).thenReturn(ApiResponse.ok(List.of(new CatalogMinStockClient.MinStock(7, 5),
                new CatalogMinStockClient.MinStock(8, 2), new CatalogMinStockClient.MinStock(9, null))));
        // SP 7 ở kho 1 khả dụng 4 < 5 → báo; SP 8 ở kho 1 khả dụng 2 = ngưỡng → không báo
        List<StockBalanceRepository.AvailableRow> rows = List.of(available(7, 1, 4), available(8, 1, 2));
        when(balances.findAvailableWithoutSetting(true, List.of(-1), List.of(7, 8))).thenReturn(rows);

        List<MinStockService.LowStockRow> out = service.belowMin(true, List.of());

        assertThat(out).containsExactly(new MinStockService.LowStockRow(7, 1, 5, 4, true),
                new MinStockService.LowStockRow(5, 2, 10, 3, false));
        assertThat(out.get(0).shortage()).isEqualTo(1);
    }

    @Test
    void catalogDownKeepsWarehouseThresholds() {
        StockBalanceRepository.BelowMinRow own = belowMin(5, 2, 10, 3);
        when(balances.findBelowMin(eq(false), any())).thenReturn(List.of(own));
        when(catalog.minStock()).thenThrow(new RuntimeException("catalog down"));

        assertThat(service.belowMin(false, List.of(2))).extracting(MinStockService.LowStockRow::productId)
                .containsExactly(5);
        verify(balances, never()).findAvailableWithoutSetting(anyBoolean(), any(), any());
    }

    @Test
    void noAssignedWarehouseReturnsNothing() {
        assertThat(service.belowMin(false, List.of())).isEmpty();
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
