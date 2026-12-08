package com.microinvent.report.report;

import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.report.client.CatalogClient;
import com.microinvent.report.client.InventoryFeedClient;
import com.microinvent.report.client.ReportSourceClients;
import com.microinvent.report.readmodel.StockSnapshotService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Báo cáo tồn kho theo thời điểm (API #62, SRS 3.7.1) – 6 cột: tồn thực, đang giữ, khả dụng, đang thuê/mượn, đang
 * chuyển đến, hư hỏng (+ giá trị theo giá vốn bình quân). Hôm nay (hoặc không truyền ngày) = tồn hiện tại đọc trực
 * tiếp từ inventory-service; ngày trước = ảnh chụp cuối ngày stock_snapshots (T36), chưa có ảnh của đúng ngày thì
 * dùng ảnh gần nhất trước đó và trả {@code dataDate}.
 */
@Service
public class StockReportService {

    private static final Logger log = LoggerFactory.getLogger(StockReportService.class);

    public enum GroupBy { DETAIL, PRODUCT, WAREHOUSE, GROUP, TOTAL }

    /** Nguồn số liệu: LIVE = tồn hiện tại, SNAPSHOT = ảnh chụp cuối ngày, NONE = chưa có ảnh chụp nào. */
    public enum Source { LIVE, SNAPSHOT, NONE }

    /**
     * Một dòng báo cáo tồn. Trường của chiều không gộp để null (vd groupBy=WAREHOUSE thì product* null).
     *
     * @param productCount số sản phẩm có dòng tồn trong nhóm dòng này
     */
    public record StockLine(Integer warehouseId, String warehouseCode, String warehouseName, Integer productId,
            String productCode, String productName, String unit, Integer groupId, String groupName, int productCount,
            long onHand, long hold, long available, long rentedLoaned, long inTransitIn, long damaged,
            BigDecimal value) {
    }

    public record StockReport(LocalDate requestedDate, LocalDate dataDate, Source source, GroupBy groupBy,
            StockLine totals, List<StockLine> rows) {
    }

    /** Tồn trong phạm vi tại một thời điểm, chưa gộp (dùng chung cho báo cáo tồn, so sánh kho, dashboard). */
    public record Balances(LocalDate dataDate, Source source, List<ReportDao.SnapshotRow> rows) {
    }

    private final StockSnapshotService snapshots;
    private final ReportDao dao;
    private final NameLookup names;
    private final Clock clock;

    public StockReportService(StockSnapshotService snapshots, ReportDao dao, NameLookup names, Clock clock) {
        this.snapshots = snapshots;
        this.dao = dao;
        this.names = names;
        this.clock = clock;
    }

    public StockReport inventory(LocalDate date, List<Integer> warehouseIds, Integer groupId, Integer productId,
            String groupByParam, boolean hideZero) {
        GroupBy groupBy = parse(groupByParam);
        ReportScope scope = ReportScope.of(warehouseIds);
        LocalDate today = LocalDate.now(clock);
        LocalDate requested = date == null ? today : date;
        Balances b = balances(requested, scope);
        List<ReportDao.SnapshotRow> rows = b.rows().stream()
                .filter(r -> productId == null || productId.equals(r.productId()))
                .filter(r -> !hideZero || r.qtyOnHand() != 0 || r.qtyInTransit() != 0 || r.qtyRentedLoaned() != 0)
                .toList();
        Map<Integer, CatalogClient.Product> products = names.products(
                rows.stream().map(ReportDao.SnapshotRow::productId).collect(java.util.stream.Collectors.toSet()));
        if (groupId != null) {
            rows = rows.stream().filter(r -> products.containsKey(r.productId())
                    && groupId.equals(products.get(r.productId()).groupId())).toList();
        }
        Map<Integer, ReportSourceClients.Warehouse> warehouses = names.warehouses();
        List<StockLine> lines = aggregate(rows, groupBy, products, warehouses);
        StockLine totals = aggregate(rows, GroupBy.TOTAL, products, warehouses).stream().findFirst()
                .orElse(empty());
        return new StockReport(requested, b.dataDate(), b.source(), groupBy, totals, lines);
    }

    /** Tồn của phạm vi kho tại ngày {@code day} (hôm nay trở đi = tồn hiện tại). */
    public Balances balances(LocalDate day, ReportScope scope) {
        if (scope.isEmpty()) {
            return new Balances(day, Source.NONE, List.of());
        }
        LocalDate today = LocalDate.now(clock);
        if (!day.isBefore(today)) {
            List<InventoryFeedClient.Balance> live;
            try {
                live = snapshots.currentBalances();
            } catch (RuntimeException ex) {
                SourceErrors.clientError(ex).ifPresent(e -> {
                    throw e;
                });
                log.warn("Không đọc được tồn hiện tại ở inventory-service: {}", ex.toString());
                throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "Không đọc được tồn kho hiện tại");
            }
            List<ReportDao.SnapshotRow> rows = live.stream().filter(x -> scope.contains(x.warehouseId()))
                    .map(x -> new ReportDao.SnapshotRow(x.warehouseId(), x.productId(), x.qtyOnHand(), x.qtyHold(),
                            x.qtyDamaged(), StockSnapshotService.available(x), x.qtyInTransitIn(),
                            x.qtyRentedLoaned(), StockSnapshotService.value(x)))
                    .toList();
            return new Balances(today, Source.LIVE, rows);
        }
        LocalDate snap = dao.latestSnapshotDate(day);
        if (snap == null) {
            return new Balances(null, Source.NONE, List.of());
        }
        return new Balances(snap, Source.SNAPSHOT, dao.snapshot(snap, scope));
    }

    static GroupBy parse(String v) {
        if (v == null || v.isBlank()) {
            return GroupBy.DETAIL;
        }
        try {
            return GroupBy.valueOf(v.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "groupBy phải là detail, product, warehouse, group hoặc total");
        }
    }

    static List<StockLine> aggregate(List<ReportDao.SnapshotRow> rows, GroupBy groupBy,
            Map<Integer, CatalogClient.Product> products, Map<Integer, ReportSourceClients.Warehouse> warehouses) {
        Map<List<Object>, Acc> acc = new LinkedHashMap<>();
        for (ReportDao.SnapshotRow r : rows) {
            CatalogClient.Product p = products.get(r.productId());
            Integer group = p == null ? null : p.groupId();
            List<Object> key = switch (groupBy) {
                case DETAIL -> java.util.Arrays.asList(r.warehouseId(), r.productId());
                case PRODUCT -> java.util.Arrays.asList(r.productId());
                case WAREHOUSE -> java.util.Arrays.asList(r.warehouseId());
                case GROUP -> java.util.Arrays.asList(group);
                case TOTAL -> List.of();
            };
            acc.computeIfAbsent(key, k -> new Acc(groupBy, r, p)).add(r);
        }
        List<StockLine> out = new ArrayList<>();
        for (Acc a : acc.values()) {
            out.add(a.line(warehouses));
        }
        out.sort(Comparator.comparing(StockLine::warehouseCode, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(StockLine::groupName, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(StockLine::productCode, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(StockLine::warehouseId, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(StockLine::productId, Comparator.nullsLast(Comparator.naturalOrder())));
        return out;
    }

    private static StockLine empty() {
        return new StockLine(null, null, null, null, null, null, null, null, null, 0, 0, 0, 0, 0, 0, 0,
                BigDecimal.ZERO);
    }

    private static final class Acc {
        final GroupBy groupBy;
        final Integer warehouseId;
        final CatalogClient.Product product;
        final Integer productId;
        final Set<Integer> productIds = new TreeSet<>();
        long onHand;
        long hold;
        long available;
        long rented;
        long inTransit;
        long damaged;
        BigDecimal value = BigDecimal.ZERO;

        Acc(GroupBy groupBy, ReportDao.SnapshotRow first, CatalogClient.Product product) {
            this.groupBy = groupBy;
            this.warehouseId = first.warehouseId();
            this.productId = first.productId();
            this.product = product;
        }

        void add(ReportDao.SnapshotRow r) {
            productIds.add(r.productId());
            onHand += r.qtyOnHand();
            hold += r.qtyHold();
            available += r.qtyAvailable();
            rented += r.qtyRentedLoaned();
            inTransit += r.qtyInTransit();
            damaged += r.qtyDamaged();
            value = value.add(r.stockValue());
        }

        StockLine line(Map<Integer, ReportSourceClients.Warehouse> warehouses) {
            boolean hasWh = groupBy == GroupBy.DETAIL || groupBy == GroupBy.WAREHOUSE;
            boolean hasProduct = groupBy == GroupBy.DETAIL || groupBy == GroupBy.PRODUCT;
            boolean hasGroup = hasProduct || groupBy == GroupBy.GROUP;
            ReportSourceClients.Warehouse w = hasWh ? warehouses.get(warehouseId) : null;
            CatalogClient.Product p = product;
            return new StockLine(hasWh ? warehouseId : null, w == null ? null : w.code(), w == null ? null : w.name(),
                    hasProduct ? productId : null, hasProduct && p != null ? p.code() : null,
                    hasProduct && p != null ? p.name() : null, hasProduct && p != null ? p.unit() : null,
                    hasGroup && p != null ? p.groupId() : null, hasGroup && p != null ? p.groupName() : null,
                    productIds.size(), onHand, hold, available, rented, inTransit, damaged, value);
        }
    }

    /** Dùng trong so sánh kho: SL sản phẩm khác nhau có tồn > 0. */
    static long distinctInStock(List<ReportDao.SnapshotRow> rows) {
        return rows.stream().filter(r -> r.qtyOnHand() > 0).map(ReportDao.SnapshotRow::productId)
                .filter(Objects::nonNull).distinct().count();
    }
}
