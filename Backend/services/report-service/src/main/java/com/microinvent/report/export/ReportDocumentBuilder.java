package com.microinvent.report.export;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.report.client.ReportSourceClients;
import com.microinvent.report.export.ReportDocument.Kind;
import com.microinvent.report.export.ReportDocument.Meta;
import com.microinvent.report.export.ReportDocument.Table;
import com.microinvent.report.export.ReportDocument.TableBuilder;
import com.microinvent.report.report.Amounts;
import com.microinvent.report.report.NameLookup;
import com.microinvent.report.report.OperationsReportService;
import com.microinvent.report.report.ReportParamChecks;
import com.microinvent.report.report.ReportScope;
import com.microinvent.report.report.SalesReportService;
import com.microinvent.report.report.StockReportService;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Chạy báo cáo (đúng service mà API #62–69 dùng, nên cùng phạm vi kho và quyền của người yêu cầu) rồi chuyển kết quả
 * thành {@link ReportDocument} để ghi ra Excel / PDF. Phải gọi trong ngữ cảnh tenant + người dùng của người yêu cầu.
 */
@Component
public class ReportDocumentBuilder {

    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DMY_HM = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    /** Giới hạn số nhóm / dòng khi xuất (API xem trên màn hình mặc định 100). */
    static final int EXPORT_LIMIT_DEFAULT = 1000;
    static final int EXPORT_LIMIT_MAX = 5000;
    static final int DEBT_LIMIT_MAX = 500;

    /**
     * Kiểm tham số của job xuất theo đúng quy tắc API xem tương ứng (400 ngay khi tạo job). Gọi trước khi tạo job.
     */
    static void validate(ReportExportType type, ExportParams p, LocalDate today) {
        switch (type) {
            case INVENTORY -> ReportParamChecks.groupBy(p.groupBy());
            case IMPORT_EXPORT -> {
                ReportParamChecks.dateRange(p.from(), p.to(), today);
                ReportParamChecks.importDim(p.importBy());
                ReportParamChecks.salesDim(p.exportBy());
                ReportParamChecks.between("limit", p.limit(), 1, EXPORT_LIMIT_MAX);
            }
            case REVENUE, PROFIT -> {
                ReportParamChecks.dateRange(p.from(), p.to(), today);
                ReportParamChecks.period(p.period());
                ReportParamChecks.salesDim(p.by());
                ReportParamChecks.between("limit", p.limit(), 1, EXPORT_LIMIT_MAX);
            }
            case RENTALS -> {
                ReportParamChecks.dateRange(p.from(), p.to(), today);
                ReportParamChecks.rentalState(p.state());
                ReportParamChecks.rentalType(p.rentalType());
            }
            case DEBTS -> {
                ReportParamChecks.between("overdueDays", p.overdueDays(), 1, 3650);
                ReportParamChecks.between("limit", p.limit(), 1, DEBT_LIMIT_MAX);
            }
            case WAREHOUSE_COMPARE -> ReportParamChecks.dateRange(p.from(), p.to(), today);
            case TRANSFERS -> {
                ReportParamChecks.dateRange(p.from(), p.to(), today);
                ReportParamChecks.transferStatuses(p.statuses());
                ReportParamChecks.between("overdueDays", p.overdueDays(), 1, 365);
            }
        }
    }

    private final StockReportService stock;
    private final SalesReportService sales;
    private final OperationsReportService operations;
    private final NameLookup names;
    private final Clock clock;

    public ReportDocumentBuilder(StockReportService stock, SalesReportService sales,
            OperationsReportService operations, NameLookup names, Clock clock) {
        this.stock = stock;
        this.sales = sales;
        this.operations = operations;
        this.names = names;
        this.clock = clock;
    }

    public ReportDocument build(ReportExportType type, ExportParams p) {
        List<Meta> meta = new ArrayList<>();
        UserContext user = UserContextHolder.get();
        meta.add(new Meta("Người xuất", user.username() == null ? String.valueOf(user.userId()) : user.username()));
        meta.add(new Meta("Thời điểm xuất", LocalDateTime.now(clock).format(DMY_HM)));
        meta.add(new Meta("Phạm vi kho", scopeLabel(p.warehouseIds())));
        List<Table> tables = switch (type) {
            case INVENTORY -> inventory(p, meta);
            case IMPORT_EXPORT -> importExport(p, meta);
            case REVENUE -> revenue(p, meta, false);
            case PROFIT -> revenue(p, meta, true);
            case RENTALS -> rentals(p, meta);
            case DEBTS -> debts(p, meta);
            case WAREHOUSE_COMPARE -> compare(p, meta);
            case TRANSFERS -> transfers(p, meta);
        };
        return new ReportDocument(type.title(), List.copyOf(meta), tables);
    }

    // ------------------------------------------------------------------ từng báo cáo

    private List<Table> inventory(ExportParams p, List<Meta> meta) {
        StockReportService.StockReport r = stock.inventory(p.date(), p.warehouseIds(), p.groupId(), p.productId(),
                p.groupBy(), Boolean.TRUE.equals(p.hideZero()));
        meta.add(new Meta("Ngày xem", fmt(r.requestedDate())));
        meta.add(new Meta("Số liệu tại", switch (r.source()) {
            case LIVE -> "Tồn hiện tại";
            case SNAPSHOT -> "Ảnh chụp cuối ngày " + fmt(r.dataDate());
            case NONE -> "Chưa có ảnh chụp tồn kho trước ngày này";
        }));
        meta.add(new Meta("Gộp theo", label(r.groupBy().name())));
        TableBuilder t = new TableBuilder("Tồn kho").text("Mã kho").text("Tên kho").text("Mã SP").text("Tên SP")
                .text("ĐVT").text("Nhóm").col("Số SP", Kind.INT).col("Tồn thực", Kind.INT)
                .col("Đang giữ", Kind.INT).col("Khả dụng", Kind.INT).col("Thuê / mượn", Kind.INT)
                .col("Đang chuyển đến", Kind.INT).col("Hư hỏng", Kind.INT).col("Giá trị tồn", Kind.MONEY);
        for (StockReportService.StockLine l : r.rows()) {
            t.row(l.warehouseCode(), l.warehouseName(), l.productCode(), l.productName(), l.unit(), l.groupName(),
                    l.productCount(), l.onHand(), l.hold(), l.available(), l.rentedLoaned(), l.inTransitIn(),
                    l.damaged(), l.value());
        }
        t.dropEmptyText();
        StockReportService.StockLine s = r.totals();
        TableBuilder total = new TableBuilder("Tổng cộng").col("Số SP", Kind.INT).col("Tồn thực", Kind.INT)
                .col("Đang giữ", Kind.INT).col("Khả dụng", Kind.INT).col("Thuê / mượn", Kind.INT)
                .col("Đang chuyển đến", Kind.INT).col("Hư hỏng", Kind.INT).col("Giá trị tồn", Kind.MONEY)
                .row(s.productCount(), s.onHand(), s.hold(), s.available(), s.rentedLoaned(), s.inTransitIn(),
                        s.damaged(), s.value());
        return List.of(t.build(), total.build());
    }

    private List<Table> importExport(ExportParams p, List<Meta> meta) {
        SalesReportService.ImportExportReport r = sales.importExport(p.from(), p.to(), p.warehouseIds(),
                p.importBy(), p.exportBy(), p.limitOr(EXPORT_LIMIT_DEFAULT, EXPORT_LIMIT_MAX));
        meta.add(new Meta("Khoảng ngày", fmt(r.from()) + " – " + fmt(r.to())));
        meta.add(new Meta("Tổng nhập", r.imports().totalQty() + " SP, " + money(r.imports().totalAmount())));
        meta.add(new Meta("Tổng xuất bán", r.exports().totalQty() + " SP, " + money(r.exports().totalAmount())));
        return List.of(side("Nhập hàng", r.imports()), side("Xuất bán", r.exports()), daily(r.daily()));
    }

    private static Table side(String name, SalesReportService.Side s) {
        TableBuilder t = new TableBuilder(name + " theo " + label(s.by())).col("ID", Kind.INT).text("Mã")
                .text("Tên").col("Số lượng", Kind.INT).col("Thành tiền", Kind.MONEY);
        s.rows().forEach(l -> t.row(l.key(), l.code(), l.name(), l.qty(), l.amount()));
        return t.dropEmptyText().build();
    }

    private static Table daily(List<SalesReportService.DailyFlow> days) {
        TableBuilder t = new TableBuilder("Theo ngày").col("Ngày", Kind.DATE).col("SL nhập", Kind.INT)
                .col("Giá trị nhập", Kind.MONEY).col("SL xuất", Kind.INT).col("Giá trị xuất", Kind.MONEY);
        days.forEach(d -> t.row(d.date(), d.importQty(), d.importValue(), d.exportQty(), d.exportValue()));
        return t.build();
    }

    private List<Table> revenue(ExportParams p, List<Meta> meta, boolean profit) {
        SalesReportService.RevenueReport r = sales.revenue(p.period(), p.by(), p.from(), p.to(), p.warehouseIds(),
                p.limitOr(EXPORT_LIMIT_DEFAULT, EXPORT_LIMIT_MAX), profit);
        meta.add(new Meta("Khoảng ngày", fmt(r.from()) + " – " + fmt(r.to())));
        meta.add(new Meta("Kỳ", label(r.period().name())));
        meta.add(new Meta("Gộp theo", label(r.by().name())));
        meta.add(new Meta("Doanh thu", money(r.totals().revenue())));
        meta.add(new Meta("Giá vốn", money(r.totals().cost())));
        meta.add(new Meta("Lợi nhuận", money(r.totals().profit())));
        List<Table> tables = new ArrayList<>();
        TableBuilder series = amountCols(new TableBuilder("Theo kỳ").text("Kỳ").col("Từ ngày", Kind.DATE));
        r.series().forEach(b -> series.row(withAmounts(b.amounts(), b.bucket(), b.start())));
        tables.add(series.build());
        TableBuilder src = amountCols(new TableBuilder("Theo nguồn").text("Nguồn"));
        r.bySourceType().forEach((k, a) -> src.row(withAmounts(a, sourceLabel(k))));
        tables.add(src.build());
        if (!r.groups().isEmpty()) {
            TableBuilder g = amountCols(new TableBuilder("Theo " + label(r.by().name())).col("ID", Kind.INT)
                    .text("Mã").text("Tên"));
            r.groups().forEach(x -> g.row(withAmounts(x.amounts(), x.key(), x.code(), x.name())));
            tables.add(g.dropEmptyText().build());
        }
        return tables;
    }

    private static TableBuilder amountCols(TableBuilder t) {
        return t.col("Số lượng", Kind.INT).col("Doanh thu", Kind.MONEY).col("Giá vốn", Kind.MONEY)
                .col("Lợi nhuận", Kind.MONEY).col("Tỷ suất LN (%)", Kind.DECIMAL);
    }

    private static Object[] withAmounts(Amounts a, Object... first) {
        Object[] out = new Object[first.length + 5];
        System.arraycopy(first, 0, out, 0, first.length);
        out[first.length] = a.qty();
        out[first.length + 1] = a.revenue();
        out[first.length + 2] = a.cost();
        out[first.length + 3] = a.profit();
        out[first.length + 4] = a.margin();
        return out;
    }

    private static String sourceLabel(String k) {
        return switch (k) {
            case "SALE" -> "Bán hàng";
            case "RENT" -> "Cho thuê";
            case "RETURN_FEE" -> "Phí đổi / trả";
            case "REFUND" -> "Hoàn tiền hàng trả";
            default -> k;
        };
    }

    private List<Table> rentals(ExportParams p, List<Meta> meta) {
        OperationsReportService.RentalReport r = operations.rentals(p.from(), p.to(), p.warehouseIds(), p.state(),
                p.rentalType());
        OperationsReportService.RentalSummary s = r.summary();
        meta.add(new Meta("Khoảng ngày", fmt(r.from()) + " – " + fmt(r.to())));
        meta.add(new Meta("Hợp đồng", s.contracts() + " (chưa trả " + s.notReturned() + ", quá hạn " + s.overdue()
                + ", đã trả " + s.returned() + ")"));
        meta.add(new Meta("Tiền thuê đã thu", money(s.rentCollected())));
        meta.add(new Meta("Còn phải thu", money(s.outstanding())));
        if (r.truncated()) {
            meta.add(new Meta("Lưu ý", "Danh sách bị giới hạn " + OperationsReportService.SOURCE_LIMIT
                    + " hợp đồng – số liệu có thể thiếu, hãy thu hẹp khoảng ngày / kho"));
        }
        TableBuilder c = new TableBuilder("Hợp đồng").text("Mã phiếu").text("Loại").text("Kho").text("Khách hàng")
                .col("Ngày bắt đầu", Kind.DATE).col("Hạn trả", Kind.DATE).text("Trạng thái").text("Tình trạng")
                .col("Quá hạn (ngày)", Kind.INT).col("Tiền cọc", Kind.MONEY).col("Tiền thuê", Kind.MONEY)
                .col("Tiền phạt", Kind.MONEY).col("Đã thu", Kind.MONEY).col("Còn nợ", Kind.MONEY);
        TableBuilder items = new TableBuilder("Hàng thuê").text("Mã phiếu").text("Mã SP").text("Tên SP")
                .col("SL", Kind.INT).col("Đã trả", Kind.INT).col("Còn ở khách", Kind.INT)
                .col("Đơn giá / ngày", Kind.MONEY);
        for (OperationsReportService.RentalRow row : r.contracts()) {
            ReportSourceClients.RentalContract x = row.contract();
            c.row(x.code(), x.rentalType(), row.warehouseCode(), x.customerName(), x.startDate(), x.dueDate(),
                    x.status(), x.state(), x.overdueDays(), x.depositAmount(), x.totalRent(), x.penaltyAmount(),
                    x.paidAmount(), x.outstanding());
            if (x.items() != null) {
                x.items().forEach(i -> items.row(x.code(), i.productCode(), i.productName(), i.qty(), i.returnedQty(),
                        i.qty() - i.returnedQty(), i.dailyRate()));
            }
        }
        return List.of(c.build(), items.build());
    }

    private List<Table> debts(ExportParams p, List<Meta> meta) {
        OperationsReportService.DebtReport r = operations.debts(p.warehouseIds(), p.overdueDays(),
                p.limit() == null ? DEBT_LIMIT_MAX : p.limit());
        meta.add(new Meta("Tổng còn phải thu (đã trừ cọc)", money(r.totalNetOutstanding())));
        if (r.unavailable() != null && !r.unavailable().isEmpty()) {
            meta.add(new Meta("Thiếu số liệu từ", String.join(", ", r.unavailable())));
        }
        List<Table> tables = new ArrayList<>();
        ReportSourceClients.ReceivableSummary s = r.sales();
        if (s != null) {
            meta.add(new Meta("Bán hàng: còn phải thu", money(s.netOutstanding()) + " (quá hạn "
                    + money(s.overdueAmount())
                    + ", " + s.overdueSlipCount() + " phiếu; quá hạn sau " + s.overdueDays() + " ngày)"));
            TableBuilder cus = new TableBuilder("Khách nợ nhiều nhất").text("Mã KH").text("Tên khách")
                    .text("Điện thoại").col("Số phiếu", Kind.INT).col("Tổng tiền", Kind.MONEY)
                    .col("Đã trả", Kind.MONEY).col("Còn nợ", Kind.MONEY).col("Cọc còn lại", Kind.MONEY)
                    .col("Nợ sau cọc", Kind.MONEY).col("Nợ quá hạn", Kind.MONEY).col("Phiếu quá hạn", Kind.INT)
                    .col("Phiếu cũ nhất", Kind.DATE);
            nn(s.topCustomers()).forEach(x -> cus.row(x.customerCode(), x.customerName(), x.phone(), x.slipCount(),
                    x.totalAmount(), x.paidAmount(), x.outstanding(), x.depositRemaining(), x.netOutstanding(),
                    x.overdueAmount(), x.overdueSlipCount(), x.oldestExportDate()));
            tables.add(cus.build());
            TableBuilder slips = new TableBuilder("Phiếu bán quá hạn").text("Mã phiếu").text("Mã KH")
                    .text("Tên khách").text("Điện thoại").col("Ngày xuất", Kind.DATETIME).col("Hạn trả", Kind.DATE)
                    .col("Số ngày nợ", Kind.INT).col("Quá hạn (ngày)", Kind.INT).col("Tổng tiền", Kind.MONEY)
                    .col("Đã trả", Kind.MONEY).col("Còn nợ", Kind.MONEY);
            nn(s.overdueSlips()).forEach(x -> slips.row(x.slipCode(), x.customerCode(), x.customerName(), x.phone(),
                    x.exportDate(), x.dueDate(), x.daysSinceExport(), x.daysOverdue(), x.totalAmount(),
                    x.paidAmount(), x.outstanding()));
            tables.add(slips.build());
        }
        OperationsReportService.RentalDebt rd = r.rentals();
        if (rd != null) {
            meta.add(new Meta("Thuê / mượn: còn phải thu", money(rd.netOutstanding()) + " (" + rd.contracts()
                    + " hợp đồng, cọc đang giữ " + money(rd.depositHeld()) + ")"));
            TableBuilder rent = new TableBuilder("Tiền thuê chưa thu").text("Mã phiếu").text("Khách hàng")
                    .col("Hạn trả", Kind.DATE).text("Tình trạng").col("Tiền cọc", Kind.MONEY)
                    .col("Tiền thuê", Kind.MONEY).col("Tiền phạt", Kind.MONEY).col("Đã thu", Kind.MONEY)
                    .col("Còn nợ", Kind.MONEY);
            nn(rd.topContracts()).forEach(x -> rent.row(x.code(), x.customerName(), x.dueDate(), x.state(),
                    x.depositAmount(), x.totalRent(), x.penaltyAmount(), x.paidAmount(), x.outstanding()));
            tables.add(rent.build());
        }
        return tables;
    }

    private List<Table> compare(ExportParams p, List<Meta> meta) {
        OperationsReportService.CompareReport r = operations.compareWarehouses(p.date(), p.from(), p.to(),
                p.warehouseIds());
        meta.add(new Meta("Tồn kho tại", fmt(r.stockDate()) + " (" + r.stockSource() + ")"));
        meta.add(new Meta("Doanh thu từ", fmt(r.from()) + " – " + fmt(r.to())));
        TableBuilder t = new TableBuilder("So sánh kho").text("Mã kho").text("Tên kho").col("Số SP", Kind.INT)
                .col("Tồn thực", Kind.INT).col("Khả dụng", Kind.INT).col("Đang chuyển đến", Kind.INT)
                .col("Thuê / mượn", Kind.INT).col("Giá trị tồn", Kind.MONEY).col("SL xuất bán", Kind.INT)
                .col("Doanh thu bán", Kind.MONEY).col("Tổng doanh thu", Kind.MONEY);
        r.warehouses().forEach(w -> t.row(w.warehouseCode(), w.warehouseName(), w.productCount(), w.onHand(),
                w.available(), w.inTransitIn(), w.rentedLoaned(), w.stockValue(), w.exportQty(), w.salesRevenue(),
                w.totalRevenue()));
        return List.of(t.build());
    }

    private List<Table> transfers(ExportParams p, List<Meta> meta) {
        OperationsReportService.TransferReport r = operations.transfers(p.from(), p.to(), p.warehouseIds(),
                p.fromWarehouseId(), p.toWarehouseId(), p.productId(), p.statuses(),
                p.overdueDays()); // bỏ trống = cấu hình TRANSFER_OVERDUE_DAYS, giống #69
        OperationsReportService.TransferSummary s = r.summary();
        meta.add(new Meta("Khoảng ngày", fmt(r.from()) + " – " + fmt(r.to())));
        meta.add(new Meta("Số phiếu", s.total() + " (đang trên đường " + s.inTransit() + ", quá hạn " + s.overdue()
                + ", sai lệch " + s.discrepancy() + ")"));
        meta.add(new Meta("Số lượng gửi / nhận", s.qtySent() + " / " + s.qtyReceived()));
        TableBuilder t = new TableBuilder("Phiếu chuyển kho").text("Mã phiếu").text("Trạng thái").text("Kho đi")
                .text("Kho đến").col("Ngày tạo", Kind.DATETIME).col("Ngày gửi", Kind.DATETIME)
                .col("Ngày dự kiến", Kind.DATE).col("Ngày nhận", Kind.DATETIME).col("Giá trị", Kind.MONEY)
                .text("Quá hạn");
        TableBuilder items = new TableBuilder("Hàng chuyển").text("Mã phiếu").text("Mã SP").text("Tên SP")
                .col("SL gửi", Kind.INT).col("SL nhận", Kind.INT).col("Chênh lệch", Kind.INT);
        for (OperationsReportService.TransferRow row : r.transfers()) {
            ReportSourceClients.Transfer x = row.transfer();
            t.row(x.code(), x.status(), row.fromWarehouseCode(), row.toWarehouseCode(), x.createdAt(), x.shippedAt(),
                    x.expectedDate(), x.receivedAt(), x.totalValue(), row.overdue() ? "Có" : "");
            nn(row.items()).forEach(i -> items.row(x.code(), i.productCode(), i.productName(), i.qtySent(),
                    i.qtyReceived(), i.qtyReceived() == null ? null : i.qtyReceived() - i.qtySent()));
        }
        return List.of(t.build(), items.build());
    }

    // ------------------------------------------------------------------ tiện ích

    private String scopeLabel(List<Integer> requested) {
        ReportScope scope = ReportScope.of(requested);
        if (scope.all()) {
            return "Toàn hệ thống";
        }
        if (scope.isEmpty()) {
            return "Chưa được gán kho nào";
        }
        Map<Integer, ReportSourceClients.Warehouse> wh;
        try {
            wh = names.warehouses();
        } catch (RuntimeException ex) {
            wh = Map.of();
        }
        Map<Integer, ReportSourceClients.Warehouse> known = wh;
        return scope.list().stream().map(id -> known.containsKey(id) && known.get(id).code() != null
                ? known.get(id).code() : "#" + id).collect(Collectors.joining(", "));
    }

    private static <T> List<T> nn(List<T> list) {
        return list == null ? List.of() : list.stream().filter(Objects::nonNull).toList();
    }

    static String money(java.math.BigDecimal v) {
        return v == null ? "—" : PdfRenderer.format(v, Kind.MONEY);
    }

    /** Nhãn tiếng Việt cho giá trị enum của tham số (groupBy, by, period…). */
    static String label(String code) {
        if (code == null) {
            return "—";
        }
        return switch (code.toUpperCase(java.util.Locale.ROOT)) {
            case "DETAIL" -> "chi tiết";
            case "PRODUCT" -> "sản phẩm";
            case "WAREHOUSE" -> "kho";
            case "GROUP" -> "nhóm hàng";
            case "TOTAL" -> "tổng";
            case "CUSTOMER" -> "khách hàng";
            case "EMPLOYEE" -> "nhân viên";
            case "SUPPLIER" -> "nhà cung cấp";
            case "DAY" -> "ngày";
            case "WEEK" -> "tuần";
            case "MONTH" -> "tháng";
            case "QUARTER" -> "quý";
            case "YEAR" -> "năm";
            default -> code.toLowerCase(java.util.Locale.ROOT);
        };
    }

    static String fmt(LocalDate d) {
        return d == null ? "—" : d.format(DMY);
    }
}
