package com.microinvent.inventory.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.microinvent.common.alert.AlertCandidate;
import com.microinvent.inventory.repository.ReportSourceDao;
import com.microinvent.inventory.repository.StockBalanceRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class InventoryAlertServiceTest {

    StockBalanceRepository balances = mock(StockBalanceRepository.class);
    ReportSourceDao dao = mock(ReportSourceDao.class);
    static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 9, 0);
    InventoryAlertService service = new InventoryAlertService(balances, dao,
            Clock.fixed(NOW.atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault()));

    @Test
    void buildsCandidatesForEachRule() {
        StockBalanceRepository.BelowMinRow low = mock(StockBalanceRepository.BelowMinRow.class);
        when(low.getProductId()).thenReturn(5);
        when(low.getWarehouseId()).thenReturn(1);
        when(low.getAvailable()).thenReturn(2);
        when(low.getMinStock()).thenReturn(10);
        when(balances.findBelowMin(true, List.of(-1))).thenReturn(List.of(low));
        when(dao.warehouseCodes()).thenReturn(Map.of(1, "HN01", 2, "HCM01"));
        when(dao.activeWarehouseIds()).thenReturn(Set.of(1, 2));
        when(dao.expiringHolds(NOW, 24)).thenReturn(List.of(new ReportSourceDao.HoldRow(30L, 5, 1, "HN01", 3, "Anh B",
                LocalDateTime.of(2026, 12, 1, 17, 30))));
        ReportSourceDao.TransferRow t = new ReportSourceDao.TransferRow(4, "PCK-2026-0004", "IN_TRANSIT", 1, "HN01",
                2, "HCM01", LocalDateTime.of(2026, 11, 20, 8, 0), LocalDate.of(2026, 11, 25), null);
        when(dao.overdueTransfers(3)).thenReturn(List.of(t));
        when(dao.discrepancyTransfers()).thenReturn(List.of());
        when(dao.pendingTransfers(anyInt())).thenReturn(List.of(t));
        when(dao.pendingStocktakes(anyInt())).thenReturn(List.of(new ReportSourceDao.StocktakeRow(2, "PKK-1", 2,
                "HCM01")));

        List<AlertCandidate> out = service.collect(24, 3, 24);

        assertThat(out).extracting(AlertCandidate::key).containsExactly("LOW_STOCK:1:PRODUCT:5",
                "HOLD_EXPIRING:1:HOLD:30", "TRANSFER_OVERDUE:2:TRANSFER:4", "TRANSFER_OVERDUE:1:TRANSFER:4",
                "APPROVAL_PENDING:1:TRANSFER:4", "APPROVAL_PENDING:2:STOCKTAKE:2");
        assertThat(out.get(0).title()).isEqualTo("Tồn dưới ngưỡng: {product} tại kho HN01");
        assertThat(out.get(0).message()).contains("Cần nhập thêm 8");
        assertThat(out.get(1).message()).contains("cho Anh B").contains("17:30 01/12/2026");
        assertThat(out.get(2).message()).contains("dự kiến đến 2026-11-25");
    }

    @Test
    void lowStockOfInactiveWarehouseIsSkipped() {
        StockBalanceRepository.BelowMinRow closed = mock(StockBalanceRepository.BelowMinRow.class);
        when(closed.getWarehouseId()).thenReturn(3);
        when(balances.findBelowMin(true, List.of(-1))).thenReturn(List.of(closed));
        when(dao.warehouseCodes()).thenReturn(Map.of(3, "DN01"));
        when(dao.activeWarehouseIds()).thenReturn(Set.of(1, 2));

        assertThat(service.collect(24, 3, 24)).isEmpty();
    }
}
