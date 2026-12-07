package com.microinvent.report.report;

import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.client.ReportSourceClients;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Báo cáo lấy chứng từ từ service nguồn: cho thuê (#66, rental-service), công nợ (#67, sales + rental), so sánh kho
 * (#68, tồn + doanh thu), lịch sử điều chuyển (#69, inventory-service). Phạm vi kho tính ở report-service rồi truyền
 * xuống (warehouseIds).
 */
@Service
public class OperationsReportService {

    private static final Logger log = LoggerFactory.getLogger(OperationsReportService.class);
    public static final int SOURCE_LIMIT = 2000;

    private final ReportSourceClients.Rental rental;
    private final ReportSourceClients.Sales sales;
    private final ReportSourceClients.Inventory inventory;
    private final StockReportService stock;
    private final ReportDao dao;
    private final NameLookup names;
    private final Clock clock;

    public OperationsReportService(ReportSourceClients.Rental rental, ReportSourceClients.Sales sales,
            ReportSourceClients.Inventory inventory, StockReportService stock, ReportDao dao, NameLookup names,
            Clock clock) {
        this.rental = rental;
        this.sales = sales;
        this.inventory = inventory;
        this.stock = stock;
        this.dao = dao;
        this.names = names;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ cho thuê (#66)

    /**
     * @param outstandingQty SL hàng đang ở tay khách (đã xuất − đã trả)
     * @param rentCollected tiền thuê + phạt đã thu của các hợp đồng trong danh sách
     * @param rentRevenue doanh thu thuê ghi nhận trong khoảng ngày (fact_sales RENT, theo ngày trả hàng)
     */
    public record RentalSummary(int contracts, int notReturned, int overdue, int returned, long outstandingQty,
            BigDecimal totalRent, BigDecimal penalty, BigDecimal rentCollected, BigDecimal outstanding,
            BigDecimal depositHeld, BigDecimal rentRevenue) {
    }

    public record RentalRow(ReportSourceClients.RentalContract contract, String warehouseCode,
            String warehouseName) {
    }

    /** @param truncated chạm giới hạn {@link #SOURCE_LIMIT} hợp đồng: danh sách / tổng có thể thiếu, cần thu hẹp lọc */
    public record RentalReport(LocalDate from, LocalDate to, RentalSummary summary, List<RentalRow> contracts,
            boolean truncated) {
    }

    public RentalReport rentals(LocalDate from, LocalDate to, List<Integer> warehouseIds, String state,
            String rentalType) {
        ReportScope scope = ReportScope.of(warehouseIds);
        LocalDate t = to == null ? LocalDate.now(clock) : to;
        DateRange range = DateRange.of(from, t, t, t.minusDays(29).withDayOfMonth(1));
        String st = oneOf("state", upper(state), List.of("RETURNED", "NOT_RETURNED", "OVERDUE"));
        String type = oneOf("rentalType", upper(rentalType), List.of("RENT", "LOAN"));
        List<ReportSourceClients.RentalContract> list = scope.isEmpty() ? List.of()
                : required("rental-service", () -> rental.report(scope.list(), type, st, false, null,
                        range.to().toString(), range.from().toString(), SOURCE_LIMIT));
        // Hợp đồng còn mở (chưa trả hết) luôn hiện dù bắt đầu trước from; đã trả hết chỉ hiện nếu bắt đầu trong khoảng.
        // rental-service đã lọc trong SQL (returnedFrom) trước LIMIT; lọc lại ở đây phòng service nguồn bản cũ.
        boolean truncated = list.size() >= SOURCE_LIMIT;
        list = list.stream().filter(c -> !"RETURNED".equals(c.state()) || !c.startDate().isBefore(range.from()))
                .toList();
        Map<Integer, ReportSourceClients.Warehouse> wh = names.warehouses();
        List<RentalRow> rows = list.stream().map(c -> {
            ReportSourceClients.Warehouse w = wh.get(c.warehouseId());
            return new RentalRow(c, w == null ? null : w.code(), w == null ? null : w.name());
        }).toList();
        BigDecimal rentRevenue = dao.salesByType(scope, range.from(), range.to()).stream()
                .filter(r -> "RENT".equals(r.sourceType())).map(ReportDao.SalesTypeRow::revenue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new RentalReport(range.from(), range.to(), rentalSummary(list, rentRevenue), rows, truncated);
    }

    static RentalSummary rentalSummary(List<ReportSourceClients.RentalContract> list, BigDecimal rentRevenue) {
        int notReturned = 0;
        int overdue = 0;
        int returned = 0;
        long qty = 0;
        BigDecimal rent = BigDecimal.ZERO;
        BigDecimal penalty = BigDecimal.ZERO;
        BigDecimal paid = BigDecimal.ZERO;
        BigDecimal outstanding = BigDecimal.ZERO;
        BigDecimal deposit = BigDecimal.ZERO;
        for (ReportSourceClients.RentalContract c : list) {
            switch (c.state() == null ? "" : c.state()) {
                case "RETURNED" -> returned++;
                case "OVERDUE" -> overdue++;
                default -> notReturned++;
            }
            if (!"RETURNED".equals(c.state())) {
                deposit = deposit.add(nz(c.depositAmount()));
            }
            if (c.items() != null) {
                for (ReportSourceClients.RentalItem i : c.items()) {
                    qty += Math.max(0, i.qty() - i.returnedQty());
                }
            }
            rent = rent.add(nz(c.totalRent()));
            penalty = penalty.add(nz(c.penaltyAmount()));
            paid = paid.add(nz(c.paidAmount()));
            outstanding = outstanding.add(nz(c.outstanding()));
        }
        return new RentalSummary(list.size(), notReturned, overdue, returned, qty, rent, penalty, paid, outstanding,
                deposit, rentRevenue);
    }

    // ------------------------------------------------------------------ công nợ (#67)

    /** @param netOutstanding tiền thuê chưa thu sau khi trừ tiền cọc đang giữ */
    public record RentalDebt(int contracts, BigDecimal outstanding, BigDecimal depositHeld,
            BigDecimal netOutstanding, List<ReportSourceClients.RentalContract> topContracts) {
    }

    /**
     * @param unavailable service nguồn không trả lời (báo cáo vẫn trả phần còn lại)
     * @param totalNetOutstanding tổng tiền bán + thuê chưa thu sau khi trừ cọc
     */
    public record DebtReport(ReportSourceClients.ReceivableSummary sales, RentalDebt rentals,
            BigDecimal totalNetOutstanding, List<String> unavailable) {
    }

    public DebtReport debts(List<Integer> warehouseIds, Integer overdueDays, int limit) {
        ReportScope scope = ReportScope.of(warehouseIds);
        if (scope.isEmpty()) {
            return new DebtReport(null, new RentalDebt(0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    List.of()), BigDecimal.ZERO, List.of());
        }
        List<String> unavailable = new ArrayList<>();
        ReportSourceClients.ReceivableSummary receivable = optional("sales-service", unavailable,
                () -> sales.receivableSummary(scope.list(), overdueDays, limit));
        List<ReportSourceClients.RentalContract> unpaid = optional("rental-service", unavailable,
                () -> rental.report(scope.list(), null, null, true, null, null, null, SOURCE_LIMIT));
        RentalDebt rentalDebt = rentalDebt(unpaid == null ? List.of() : unpaid, limit);
        BigDecimal total = rentalDebt.netOutstanding()
                .add(receivable == null ? BigDecimal.ZERO : nz(receivable.netOutstanding()));
        return new DebtReport(receivable, rentalDebt, total, unavailable);
    }

    static RentalDebt rentalDebt(List<ReportSourceClients.RentalContract> unpaid, int limit) {
        BigDecimal outstanding = BigDecimal.ZERO;
        BigDecimal deposit = BigDecimal.ZERO;
        BigDecimal net = BigDecimal.ZERO;
        for (ReportSourceClients.RentalContract c : unpaid) {
            BigDecimal o = nz(c.outstanding());
            // cọc chỉ còn giữ khi hợp đồng chưa tất toán; cọc tự trừ vào tiền thuê chưa thu (SRS 3.7.4)
            BigDecimal d = nz(c.depositAmount());
            outstanding = outstanding.add(o);
            deposit = deposit.add(d);
            net = net.add(o.subtract(d).max(BigDecimal.ZERO));
        }
        List<ReportSourceClients.RentalContract> top = unpaid.stream()
                .sorted(Comparator.comparing((ReportSourceClients.RentalContract c) -> nz(c.outstanding())).reversed()
                        .thenComparing(ReportSourceClients.RentalContract::id))
                .limit(limit).toList();
        return new RentalDebt(unpaid.size(), outstanding, deposit, net, top);
    }

    // ------------------------------------------------------------------ so sánh kho (#68)

    public record WarehouseCompare(Integer warehouseId, String warehouseCode, String warehouseName,
            long productCount, long onHand, long available, long inTransitIn, long rentedLoaned, BigDecimal stockValue,
            long exportQty, BigDecimal salesRevenue, BigDecimal totalRevenue) {
    }

    public record CompareReport(LocalDate stockDate, StockReportService.Source stockSource, LocalDate from,
            LocalDate to, List<WarehouseCompare> warehouses) {
    }

    public CompareReport compareWarehouses(LocalDate date, LocalDate from, LocalDate to, List<Integer> warehouseIds) {
        ReportScope scope = ReportScope.of(warehouseIds);
        LocalDate today = LocalDate.now(clock);
        LocalDate t = to == null ? today : to;
        DateRange range = DateRange.of(from, t, t, t.withDayOfMonth(1));
        StockReportService.Balances b = stock.balances(date == null ? today : date, scope);
        Map<Integer, List<ReportDao.SnapshotRow>> byWh = new LinkedHashMap<>();
        b.rows().forEach(r -> byWh.computeIfAbsent(r.warehouseId(), k -> new ArrayList<>()).add(r));
        Map<Integer, long[]> exportQty = new LinkedHashMap<>();
        Map<Integer, BigDecimal> sale = new LinkedHashMap<>();
        Map<Integer, BigDecimal> revenue = new LinkedHashMap<>();
        for (ReportDao.DailyRow r : dao.salesDaily(scope, range.from(), range.to(), List.of("SALE"),
                ReportDao.SalesDim.WAREHOUSE)) {
            exportQty.computeIfAbsent(r.key(), k -> new long[1])[0] += r.qty();
            sale.merge(r.key(), r.amount(), BigDecimal::add);
        }
        for (ReportDao.DailyRow r : dao.salesDaily(scope, range.from(), range.to(), List.of(),
                ReportDao.SalesDim.WAREHOUSE)) {
            revenue.merge(r.key(), r.amount(), BigDecimal::add);
        }
        Map<Integer, ReportSourceClients.Warehouse> wh = names.warehouses();
        java.util.Set<Integer> ids = new java.util.TreeSet<>();
        ids.addAll(byWh.keySet());
        ids.addAll(revenue.keySet());
        wh.keySet().stream().filter(scope::contains).forEach(ids::add);
        List<WarehouseCompare> out = new ArrayList<>();
        for (Integer id : ids) {
            if (id == null) {
                continue;
            }
            List<ReportDao.SnapshotRow> rows = byWh.getOrDefault(id, List.of());
            ReportSourceClients.Warehouse w = wh.get(id);
            out.add(new WarehouseCompare(id, w == null ? null : w.code(), w == null ? null : w.name(),
                    StockReportService.distinctInStock(rows),
                    rows.stream().mapToLong(ReportDao.SnapshotRow::qtyOnHand).sum(),
                    rows.stream().mapToLong(ReportDao.SnapshotRow::qtyAvailable).sum(),
                    rows.stream().mapToLong(ReportDao.SnapshotRow::qtyInTransit).sum(),
                    rows.stream().mapToLong(ReportDao.SnapshotRow::qtyRentedLoaned).sum(),
                    rows.stream().map(ReportDao.SnapshotRow::stockValue).reduce(BigDecimal.ZERO, BigDecimal::add),
                    exportQty.getOrDefault(id, new long[1])[0], sale.getOrDefault(id, BigDecimal.ZERO),
                    revenue.getOrDefault(id, BigDecimal.ZERO)));
        }
        return new CompareReport(b.dataDate(), b.source(), range.from(), range.to(), out);
    }

    // ------------------------------------------------------------------ điều chuyển (#69)

    public record TransferSummary(int total, int inTransit, int overdue, int discrepancy, Map<String, Integer> byStatus,
            long qtySent, long qtyReceived) {
    }

    public record TransferRow(ReportSourceClients.Transfer transfer, String fromWarehouseCode,
            String toWarehouseCode, boolean overdue, List<ReportSourceClients.TransferItem> items) {
    }

    public record TransferReport(LocalDate from, LocalDate to, TransferSummary summary, List<TransferRow> transfers) {
    }

    /** Trạng thái phiếu chuyển xem được trong báo cáo (nháp không tính). */
    static final List<String> TRANSFER_STATUSES = List.of("PENDING", "APPROVED", "IN_TRANSIT", "RECEIVED",
            "DISCREPANCY", "COMPLETED", "CANCELLED");

    /** @param overdueDays null = cấu hình TRANSFER_OVERDUE_DAYS của inventory-service */
    public TransferReport transfers(LocalDate from, LocalDate to, List<Integer> warehouseIds, Integer fromWarehouseId,
            Integer toWarehouseId, Integer productId, List<String> statuses, Integer overdueDays) {
        ReportScope scope = ReportScope.of(warehouseIds);
        LocalDate t = to == null ? LocalDate.now(clock) : to;
        DateRange range = DateRange.of(from, t, t, t.minusDays(29));
        List<String> picked = statuses == null ? List.of() : statuses.stream().map(OperationsReportService::upper)
                .filter(java.util.Objects::nonNull).map(x -> oneOf("statuses", x, TRANSFER_STATUSES)).toList();
        List<String> st = picked.isEmpty() ? null : picked;
        List<ReportSourceClients.TransferReport> list = scope.isEmpty() ? List.of()
                : required("inventory-service", () -> inventory.transfers(scope.list(), range.from().toString(),
                        range.to().toString(), fromWarehouseId, toWarehouseId, st, productId, overdueDays,
                        SOURCE_LIMIT));
        Map<Integer, ReportSourceClients.Warehouse> wh = names.warehouses();
        List<TransferRow> rows = list.stream().map(x -> new TransferRow(x.transfer(),
                code(wh, x.transfer().fromWarehouseId()), code(wh, x.transfer().toWarehouseId()), x.overdue(),
                x.items() == null ? List.of() : x.items())).toList();
        return new TransferReport(range.from(), range.to(), transferSummary(list), rows);
    }

    static TransferSummary transferSummary(List<ReportSourceClients.TransferReport> list) {
        Map<String, Integer> byStatus = new LinkedHashMap<>();
        int overdue = 0;
        long sent = 0;
        long received = 0;
        for (ReportSourceClients.TransferReport x : list) {
            byStatus.merge(x.transfer().status(), 1, Integer::sum);
            if (x.overdue()) {
                overdue++;
            }
            if (x.items() != null) {
                for (ReportSourceClients.TransferItem i : x.items()) {
                    sent += i.qtySent();
                    received += i.qtyReceived() == null ? 0 : i.qtyReceived();
                }
            }
        }
        return new TransferSummary(list.size(), byStatus.getOrDefault("IN_TRANSIT", 0), overdue,
                byStatus.getOrDefault("DISCREPANCY", 0), byStatus, sent, received);
    }

    // ------------------------------------------------------------------ tiện ích

    private static String code(Map<Integer, ReportSourceClients.Warehouse> wh, Integer id) {
        ReportSourceClients.Warehouse w = wh.get(id);
        return w == null ? null : w.code();
    }

    /** Gọi service nguồn bắt buộc: lỗi 4xx trả lại nguyên mã, lỗi khác → 503 cho người xem. */
    static <T> T required(String service, Supplier<ApiResponse<T>> call) {
        try {
            ApiResponse<T> res = call.get();
            if (res == null || res.data() == null) {
                throw new IllegalStateException("không có dữ liệu");
            }
            return res.data();
        } catch (RuntimeException ex) {
            SourceErrors.clientError(ex).ifPresent(e -> {
                throw e; // lỗi 4xx (vd tenant không tồn tại) trả lại đúng mã
            });
            log.warn("Báo cáo: gọi {} lỗi: {}", service, ex.toString());
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "Không lấy được dữ liệu từ " + service);
        }
    }

    /** Gọi service nguồn không bắt buộc: lỗi → null và ghi tên service vào {@code unavailable}. */
    static <T> T optional(String service, List<String> unavailable, Supplier<ApiResponse<T>> call) {
        try {
            ApiResponse<T> res = call.get();
            return res == null ? null : res.data();
        } catch (RuntimeException ex) {
            log.warn("Báo cáo: gọi {} lỗi: {}", service, ex.toString());
            unavailable.add(service);
            return null;
        }
    }

    static String oneOf(String name, String value, List<String> allowed) {
        if (value != null && !allowed.contains(value)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, name + " phải là " + String.join(", ", allowed));
        }
        return value;
    }

    static String upper(String v) {
        return v == null || v.isBlank() ? null : v.trim().toUpperCase(Locale.ROOT);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
