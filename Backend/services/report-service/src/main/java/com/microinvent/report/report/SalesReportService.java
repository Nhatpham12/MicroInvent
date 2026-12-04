package com.microinvent.report.report;

import com.microinvent.report.client.CatalogClient;
import com.microinvent.report.client.ReportSourceClients;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Báo cáo doanh thu (#64), lợi nhuận (#65) và nhập / xuất (#63) trên read model fact_sales / fact_stock_movements.
 * Doanh thu = bán (SALE) + tiền thuê & phạt (RENT) + phí đổi trả (RETURN_FEE) − hàng trả lại (REFUND, ghi âm). Chuyển
 * kho nội bộ không có trong fact_sales nên không bao giờ thành doanh thu (SRS 3.7.2, kịch bản 8.5 #10).
 */
@Service
public class SalesReportService {

    static final String RETAIL = "Khách lẻ";

    /** Doanh thu một kỳ (bucket = nhãn kỳ, start = ngày đầu kỳ). */
    public record Bucket(String bucket, LocalDate start, Amounts amounts) {
    }

    /** Một đối tượng của chiều gộp (SP / khách / nhân viên / kho) kèm số liệu từng kỳ. */
    public record Group(Integer key, String code, String name, Amounts amounts, List<Bucket> series) {
    }

    public record RevenueReport(ReportPeriod period, ReportDao.SalesDim by, LocalDate from, LocalDate to,
            Amounts totals, Map<String, Amounts> bySourceType, List<Bucket> series, List<Group> groups) {
    }

    public record Line(Integer key, String code, String name, long qty, BigDecimal amount) {
    }

    public record Side(String by, long totalQty, BigDecimal totalAmount, List<Line> rows) {
    }

    public record DailyFlow(LocalDate date, long importQty, BigDecimal importValue, long exportQty,
            BigDecimal exportValue) {
    }

    /** imports: tiền nhập theo giá vốn lúc nhập; exports: tiền bán (chưa VAT) của phiếu bán. */
    public record ImportExportReport(LocalDate from, LocalDate to, Side imports, Side exports,
            List<DailyFlow> daily) {
    }

    private final ReportDao dao;
    private final NameLookup names;
    private final Clock clock;

    public SalesReportService(ReportDao dao, NameLookup names, Clock clock) {
        this.dao = dao;
        this.names = names;
        this.clock = clock;
    }

    /** @param sortByProfit true = báo cáo lợi nhuận (#65): nhóm có lợi nhuận cao nhất trước */
    public RevenueReport revenue(String periodParam, String byParam, LocalDate from, LocalDate to,
            List<Integer> warehouseIds, int limit, boolean sortByProfit) {
        ReportPeriod period = ReportPeriod.parse(periodParam);
        ReportDao.SalesDim by = ReportDao.SalesDim.parse(byParam, ReportDao.SalesDim.TOTAL);
        ReportScope scope = ReportScope.of(warehouseIds);
        LocalDate t = to == null ? LocalDate.now(clock) : to;
        DateRange range = DateRange.of(from, t, t, period.defaultFrom(t));
        List<ReportDao.DailyRow> rows = dao.salesDaily(scope, range.from(), range.to(), List.of(), by);

        Map<LocalDate, Amounts> buckets = new TreeMap<>();
        Map<Integer, Map<LocalDate, Amounts>> perKey = new LinkedHashMap<>();
        Map<Integer, Amounts> keyTotals = new HashMap<>();
        Amounts totals = Amounts.ZERO;
        for (ReportDao.DailyRow r : rows) {
            LocalDate start = period.start(r.day());
            buckets.merge(start, Amounts.of(r.qty(), r.amount(), r.cost()), Amounts::plus);
            totals = totals.plus(r.qty(), r.amount(), r.cost());
            if (by != ReportDao.SalesDim.TOTAL) {
                perKey.computeIfAbsent(r.key(), k -> new TreeMap<>())
                        .merge(start, Amounts.of(r.qty(), r.amount(), r.cost()), Amounts::plus);
                keyTotals.merge(r.key(), Amounts.of(r.qty(), r.amount(), r.cost()), Amounts::plus);
            }
        }
        List<Bucket> series = buckets.entrySet().stream()
                .map(e -> new Bucket(period.label(e.getKey()), e.getKey(), e.getValue())).toList();

        Comparator<Map.Entry<Integer, Amounts>> order = Comparator.comparing(
                e -> sortByProfit ? e.getValue().profit() : e.getValue().revenue());
        List<Integer> keys = keyTotals.entrySet().stream()
                .sorted(order.reversed().thenComparing(Map.Entry::getKey, Comparator.nullsLast(
                        Comparator.naturalOrder())))
                .limit(limit).map(Map.Entry::getKey).toList();
        Map<Integer, NameLookup.Name> labels = labels(by, keys);
        List<Group> groups = new ArrayList<>();
        for (Integer k : keys) {
            NameLookup.Name n = labels.get(k);
            List<Bucket> s = perKey.get(k).entrySet().stream()
                    .map(e -> new Bucket(period.label(e.getKey()), e.getKey(), e.getValue())).toList();
            groups.add(new Group(k, n == null ? null : n.code(), n == null ? null : n.name(), keyTotals.get(k), s));
        }
        Map<String, Amounts> byType = new LinkedHashMap<>();
        for (ReportDao.SalesTypeRow r : dao.salesByType(scope, range.from(), range.to())) {
            byType.put(r.sourceType(), Amounts.of(r.qty(), r.revenue(), r.cost()));
        }
        return new RevenueReport(period, by, range.from(), range.to(), totals, byType, series, groups);
    }

    /**
     * Nhập / xuất (#63): nhập mua theo NCC / SP / kho, xuất bán theo khách / SP / kho, kèm số liệu từng ngày cho
     * biểu đồ. Mặc định 30 ngày gần nhất.
     */
    public ImportExportReport importExport(LocalDate from, LocalDate to, List<Integer> warehouseIds,
            String importByParam, String exportByParam, int limit) {
        ReportDao.ImportDim importBy = ReportDao.ImportDim.parse(importByParam, ReportDao.ImportDim.SUPPLIER);
        ReportDao.SalesDim exportBy = ReportDao.SalesDim.parse(exportByParam, ReportDao.SalesDim.CUSTOMER);
        ReportScope scope = ReportScope.of(warehouseIds);
        LocalDate t = to == null ? LocalDate.now(clock) : to;
        DateRange range = DateRange.of(from, t, t, t.minusDays(29));
        List<ReportDao.DailyRow> imports = dao.importsDaily(scope, range.from(), range.to(), importBy);
        List<ReportDao.DailyRow> exports = dao.salesDaily(scope, range.from(), range.to(), List.of("SALE"),
                exportBy);

        Map<LocalDate, long[]> qty = new TreeMap<>();
        Map<LocalDate, BigDecimal[]> amount = new TreeMap<>();
        for (ReportDao.DailyRow r : imports) {
            qty.computeIfAbsent(r.day(), d -> new long[2])[0] += r.qty();
            BigDecimal[] a = amount.computeIfAbsent(r.day(), d -> new BigDecimal[] {BigDecimal.ZERO,
                BigDecimal.ZERO});
            a[0] = a[0].add(r.amount());
        }
        for (ReportDao.DailyRow r : exports) {
            qty.computeIfAbsent(r.day(), d -> new long[2])[1] += r.qty();
            BigDecimal[] a = amount.computeIfAbsent(r.day(), d -> new BigDecimal[] {BigDecimal.ZERO,
                BigDecimal.ZERO});
            a[1] = a[1].add(r.amount());
        }
        List<DailyFlow> daily = new ArrayList<>();
        for (LocalDate d = range.from(); !d.isAfter(range.to()); d = d.plusDays(1)) {
            long[] q = qty.getOrDefault(d, new long[2]);
            BigDecimal[] a = amount.getOrDefault(d, new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
            daily.add(new DailyFlow(d, q[0], a[0], q[1], a[1]));
        }
        Side in = side(importBy.name(), imports, importLabels(importBy, keysOf(imports)), limit);
        Side out = side(exportBy.name(), exports, labels(exportBy, keysOf(exports)), limit);
        return new ImportExportReport(range.from(), range.to(), in, out, daily);
    }

    static Set<Integer> keysOf(List<ReportDao.DailyRow> rows) {
        return rows.stream().map(ReportDao.DailyRow::key).filter(Objects::nonNull).collect(Collectors.toSet());
    }

    static Side side(String by, List<ReportDao.DailyRow> rows, Map<Integer, NameLookup.Name> labels, int limit) {
        Map<Integer, long[]> q = new LinkedHashMap<>();
        Map<Integer, BigDecimal> a = new LinkedHashMap<>();
        long totalQty = 0;
        BigDecimal total = BigDecimal.ZERO;
        for (ReportDao.DailyRow r : rows) {
            q.computeIfAbsent(r.key(), k -> new long[1])[0] += r.qty();
            a.merge(r.key(), r.amount(), BigDecimal::add);
            totalQty += r.qty();
            total = total.add(r.amount());
        }
        List<Line> lines = new ArrayList<>();
        for (Map.Entry<Integer, BigDecimal> e : a.entrySet()) {
            NameLookup.Name n = labels.get(e.getKey());
            lines.add(new Line(e.getKey(), n == null ? null : n.code(), n == null ? null : n.name(),
                    q.get(e.getKey())[0], e.getValue()));
        }
        lines.sort(Comparator.comparing(Line::amount).reversed()
                .thenComparing(Line::key, Comparator.nullsLast(Comparator.naturalOrder())));
        return new Side(by, totalQty, total, lines.size() > limit ? lines.subList(0, limit) : lines);
    }

    /** Mã / tên của khóa chiều gộp doanh thu; khách null = khách lẻ. */
    Map<Integer, NameLookup.Name> labels(ReportDao.SalesDim by, java.util.Collection<Integer> keys) {
        Map<Integer, NameLookup.Name> m = new HashMap<>();
        List<Integer> ids = keys.stream().filter(Objects::nonNull).toList();
        switch (by) {
            case PRODUCT -> productNames(ids, m);
            case CUSTOMER -> {
                m.putAll(names.customers(ids));
                m.put(null, new NameLookup.Name(null, RETAIL));
            }
            case EMPLOYEE -> m.putAll(names.users(ids));
            case WAREHOUSE -> warehouseNames(m);
            case TOTAL -> {
            }
        }
        return m;
    }

    Map<Integer, NameLookup.Name> importLabels(ReportDao.ImportDim by, java.util.Collection<Integer> keys) {
        Map<Integer, NameLookup.Name> m = new HashMap<>();
        List<Integer> ids = keys.stream().filter(Objects::nonNull).toList();
        switch (by) {
            case SUPPLIER -> m.putAll(names.suppliers(ids));
            case PRODUCT -> productNames(ids, m);
            case WAREHOUSE -> warehouseNames(m);
            case TOTAL -> {
            }
        }
        return m;
    }

    private void productNames(List<Integer> ids, Map<Integer, NameLookup.Name> m) {
        for (Map.Entry<Integer, CatalogClient.Product> e : names.products(ids).entrySet()) {
            m.put(e.getKey(), new NameLookup.Name(e.getValue().code(), e.getValue().name()));
        }
    }

    private void warehouseNames(Map<Integer, NameLookup.Name> m) {
        for (Map.Entry<Integer, ReportSourceClients.Warehouse> e : names.warehouses().entrySet()) {
            m.put(e.getKey(), new NameLookup.Name(e.getValue().code(), e.getValue().name()));
        }
    }
}
