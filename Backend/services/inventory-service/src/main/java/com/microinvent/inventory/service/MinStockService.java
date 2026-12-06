package com.microinvent.inventory.service;

import com.microinvent.common.context.TenantContext;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.inventory.client.CatalogMinStockClient;
import com.microinvent.inventory.repository.StockBalanceRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Sản phẩm dưới ngưỡng tồn tối thiểu theo kho (SRS 3.9): ngưỡng riêng của kho (product_warehouse_settings) được ưu
 * tiên; kho không đặt riêng thì dùng ngưỡng chung products.min_stock của catalog-service. Ngưỡng chung chỉ xét ở kho
 * đã có dòng tồn của sản phẩm (đã từng nhập / chuyển đến) để không báo hàng chưa kinh doanh ở mọi kho.
 *
 * <p>Ngưỡng chung lấy qua Feign (timeout ngắn, xem application.yml) và được cache theo tenant {@link #CACHE_TTL}.
 * Người gọi phải lấy {@link #thresholds()} <b>trước</b> khi mở transaction để không giữ connection DB trong lúc chờ
 * catalog. catalog lỗi: màn tồn kho ({@link Thresholds#available()} = false) chỉ còn ngưỡng riêng; lượt quét cảnh
 * báo thì dùng {@link #requiredThresholds()} để báo 503, tránh coi cảnh báo theo ngưỡng chung là "đã hết".
 */
@Service
public class MinStockService {

    private static final Logger log = LoggerFactory.getLogger(MinStockService.class);
    static final int CHUNK = 1000;
    static final Duration CACHE_TTL = Duration.ofMinutes(2);

    /** @param general true = ngưỡng chung của sản phẩm, false = ngưỡng riêng của kho */
    public record LowStockRow(Integer productId, Integer warehouseId, int minStock, int available, boolean general) {

        public int shortage() {
            return minStock - available;
        }
    }

    /** Ngưỡng chung theo sản phẩm; {@code available} = false khi không lấy được từ catalog-service. */
    public record Thresholds(Map<Integer, Integer> general, boolean available) {

        static final Thresholds UNAVAILABLE = new Thresholds(Map.of(), false);
    }

    private record Cached(Map<Integer, Integer> general, Instant at) {
    }

    private final StockBalanceRepository balances;
    private final CatalogMinStockClient catalog;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    @Autowired
    public MinStockService(StockBalanceRepository balances, CatalogMinStockClient catalog) {
        this(balances, catalog, Clock.systemDefaultZone());
    }

    MinStockService(StockBalanceRepository balances, CatalogMinStockClient catalog, Clock clock) {
        this.balances = balances;
        this.catalog = catalog;
        this.clock = clock;
    }

    /** Ngưỡng chung (cache {@link #CACHE_TTL}); catalog lỗi thì trả {@link Thresholds#UNAVAILABLE}, không ném lỗi. */
    public Thresholds thresholds() {
        String tenant = String.valueOf(TenantContext.get());
        Instant now = clock.instant();
        Cached c = cache.get(tenant);
        if (c != null && c.at().plus(CACHE_TTL).isAfter(now)) {
            return new Thresholds(c.general(), true);
        }
        try {
            Map<Integer, Integer> m = fetch();
            cache.put(tenant, new Cached(m, now));
            return new Thresholds(m, true);
        } catch (RuntimeException ex) {
            log.warn("Không lấy được ngưỡng tồn chung ở catalog-service, chỉ xét ngưỡng riêng theo kho: {}",
                    ex.toString());
            return Thresholds.UNAVAILABLE;
        }
    }

    /** Như {@link #thresholds()} nhưng catalog lỗi thì ném 503 – dùng cho lượt quét cảnh báo. */
    public Thresholds requiredThresholds() {
        Thresholds t = thresholds();
        if (!t.available()) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE,
                    "Không lấy được ngưỡng tồn chung từ catalog-service");
        }
        return t;
    }

    /**
     * Chỉ đọc DB của inventory.
     *
     * @param allWarehouses true = mọi kho, ngược lại chỉ các kho {@code ids}
     */
    public List<LowStockRow> belowMin(boolean allWarehouses, Collection<Integer> ids, Thresholds thresholds) {
        if (!allWarehouses && (ids == null || ids.isEmpty())) {
            return List.of();
        }
        // "IN (:ids)" với danh sách rỗng lỗi cú pháp nên truyền một id giả khi lấy mọi kho
        Collection<Integer> scope = allWarehouses ? List.of(-1) : ids;
        List<LowStockRow> out = new ArrayList<>();
        for (StockBalanceRepository.BelowMinRow r : balances.findBelowMin(allWarehouses, scope)) {
            out.add(new LowStockRow(r.getProductId(), r.getWarehouseId(), r.getMinStock(), r.getAvailable(), false));
        }
        Map<Integer, Integer> general = thresholds.general();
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

    private Map<Integer, Integer> fetch() {
        Map<Integer, Integer> m = new HashMap<>();
        ApiResponse<List<CatalogMinStockClient.MinStock>> res = catalog.minStock();
        if (res == null || res.data() == null) {
            throw new IllegalStateException("catalog-service trả về rỗng");
        }
        for (CatalogMinStockClient.MinStock s : res.data()) {
            if (s.productId() != null && s.minStock() != null && s.minStock() > 0) {
                m.put(s.productId(), s.minStock());
            }
        }
        return Map.copyOf(m);
    }
}
