package com.microinvent.inventory.service;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.inventory.client.CatalogMinStockClient;
import com.microinvent.inventory.repository.StockBalanceRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Sản phẩm dưới ngưỡng tồn tối thiểu theo kho (SRS 3.9): ngưỡng riêng của kho (product_warehouse_settings) được ưu
 * tiên; kho không đặt riêng thì dùng ngưỡng chung products.min_stock của catalog-service. Ngưỡng chung chỉ xét ở kho
 * đã có dòng tồn của sản phẩm (đã từng nhập / chuyển đến) để không báo hàng chưa kinh doanh ở mọi kho.
 * catalog-service lỗi thì chỉ còn ngưỡng riêng (ghi log), không làm hỏng màn tồn kho / lượt quét cảnh báo.
 */
@Service
public class MinStockService {

    private static final Logger log = LoggerFactory.getLogger(MinStockService.class);
    static final int CHUNK = 1000;

    /** @param general true = ngưỡng chung của sản phẩm, false = ngưỡng riêng của kho */
    public record LowStockRow(Integer productId, Integer warehouseId, int minStock, int available, boolean general) {

        public int shortage() {
            return minStock - available;
        }
    }

    private final StockBalanceRepository balances;
    private final CatalogMinStockClient catalog;

    public MinStockService(StockBalanceRepository balances, CatalogMinStockClient catalog) {
        this.balances = balances;
        this.catalog = catalog;
    }

    /** @param allWarehouses true = mọi kho, ngược lại chỉ các kho {@code ids} */
    public List<LowStockRow> belowMin(boolean allWarehouses, Collection<Integer> ids) {
        // "IN (:ids)" với danh sách rỗng lỗi cú pháp nên truyền một id giả khi lấy mọi kho
        Collection<Integer> scope = allWarehouses || ids == null || ids.isEmpty() ? List.of(-1) : ids;
        if (!allWarehouses && (ids == null || ids.isEmpty())) {
            return List.of();
        }
        List<LowStockRow> out = new ArrayList<>();
        for (StockBalanceRepository.BelowMinRow r : balances.findBelowMin(allWarehouses, scope)) {
            out.add(new LowStockRow(r.getProductId(), r.getWarehouseId(), r.getMinStock(), r.getAvailable(), false));
        }
        Map<Integer, Integer> general = generalThresholds();
        if (!general.isEmpty()) {
            List<Integer> productIds = new ArrayList<>(general.keySet());
            productIds.sort(Comparator.naturalOrder());
            for (int from = 0; from < productIds.size(); from += CHUNK) {
                List<Integer> chunk = productIds.subList(from, Math.min(from + CHUNK, productIds.size()));
                for (StockBalanceRepository.AvailableRow r : balances.findAvailableWithoutSetting(allWarehouses,
                        scope, chunk)) {
                    int min = general.get(r.getProductId());
                    if (r.getAvailable() < min) {
                        out.add(new LowStockRow(r.getProductId(), r.getWarehouseId(), min, r.getAvailable(), true));
                    }
                }
            }
        }
        out.sort(Comparator.comparing(LowStockRow::warehouseId).thenComparing(LowStockRow::productId));
        return out;
    }

    Map<Integer, Integer> generalThresholds() {
        Map<Integer, Integer> m = new HashMap<>();
        try {
            ApiResponse<List<CatalogMinStockClient.MinStock>> res = catalog.minStock();
            if (res != null && res.data() != null) {
                for (CatalogMinStockClient.MinStock s : res.data()) {
                    if (s.productId() != null && s.minStock() != null && s.minStock() > 0) {
                        m.put(s.productId(), s.minStock());
                    }
                }
            }
        } catch (RuntimeException ex) {
            log.warn("Không lấy được ngưỡng tồn chung ở catalog-service, chỉ xét ngưỡng riêng theo kho: {}",
                    ex.toString());
        }
        return m;
    }
}
