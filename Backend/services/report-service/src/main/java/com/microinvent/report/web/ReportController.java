package com.microinvent.report.web;

import com.microinvent.common.security.RequireRoles;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.report.OperationsReportService;
import com.microinvent.report.report.SalesReportService;
import com.microinvent.report.report.StockReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Báo cáo (SRS 3.7, sheet API Nhật #62–69). Mọi báo cáo có bộ lọc kho {@code warehouseIds} (một / nhiều kho; bỏ
 * trống = toàn bộ kho người xem được gán, hoặc toàn hệ thống nếu có quyền). Ngày dạng yyyy-MM-dd, gồm cả 2 đầu.
 */
@Tag(name = "Báo cáo")
@RestController
@RequestMapping("/api/v1/reports")
@Validated
public class ReportController {

    private final StockReportService stock;
    private final SalesReportService sales;
    private final OperationsReportService operations;

    public ReportController(StockReportService stock, SalesReportService sales, OperationsReportService operations) {
        this.stock = stock;
        this.sales = sales;
        this.operations = operations;
    }

    @Operation(summary = "#62 Tồn kho theo thời điểm: 6 cột tồn + giá trị; groupBy=detail|product|warehouse|group|total;"
            + " date bỏ trống = hiện tại, ngày trước = ảnh chụp cuối ngày")
    @GetMapping("/inventory")
    @RequireRoles
    public ApiResponse<StockReportService.StockReport> inventory(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) List<Integer> warehouseIds,
            @RequestParam(required = false) Integer groupId, @RequestParam(required = false) Integer productId,
            @RequestParam(required = false) String groupBy,
            @RequestParam(defaultValue = "false") boolean hideZero) {
        return ApiResponse.ok(stock.inventory(date, warehouseIds, groupId, productId, groupBy, hideZero));
    }

    @Operation(summary = "#63 Nhập / xuất: nhập mua theo importBy=supplier|product|warehouse|total, xuất bán theo "
            + "exportBy=customer|product|warehouse|employee|total, kèm số liệu từng ngày; không tính chuyển kho")
    @GetMapping("/import-export")
    @RequireRoles({"ADMIN", "MANAGER", "ACCOUNTANT"})
    public ApiResponse<SalesReportService.ImportExportReport> importExport(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) List<Integer> warehouseIds,
            @RequestParam(required = false) String importBy, @RequestParam(required = false) String exportBy,
            @RequestParam(defaultValue = "100") @Min(1) @Max(1000) int limit) {
        return ApiResponse.ok(sales.importExport(from, to, warehouseIds, importBy, exportBy, limit));
    }

    @Operation(summary = "#64 Doanh thu ?period=day|week|month|quarter|year&by=total|product|customer|employee|"
            + "warehouse (bán + thuê + phí đổi trả − hàng trả lại)")
    @GetMapping("/revenue")
    @RequireRoles({"ADMIN", "MANAGER", "ACCOUNTANT"})
    public ApiResponse<SalesReportService.RevenueReport> revenue(@RequestParam(required = false) String period,
            @RequestParam(required = false) String by,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) List<Integer> warehouseIds,
            @RequestParam(defaultValue = "100") @Min(1) @Max(1000) int limit) {
        return ApiResponse.ok(sales.revenue(period, by, from, to, warehouseIds, limit, false));
    }

    @Operation(summary = "#65 Lợi nhuận = doanh thu − giá vốn (cùng tham số với doanh thu, nhóm lãi cao nhất trước)")
    @GetMapping("/profit")
    @RequireRoles({"ADMIN", "MANAGER", "ACCOUNTANT"})
    public ApiResponse<SalesReportService.RevenueReport> profit(@RequestParam(required = false) String period,
            @RequestParam(required = false) String by,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) List<Integer> warehouseIds,
            @RequestParam(defaultValue = "100") @Min(1) @Max(1000) int limit) {
        return ApiResponse.ok(sales.revenue(period, by, from, to, warehouseIds, limit, true));
    }

    @Operation(summary = "#66 Cho thuê: hàng đang thuê / mượn (kèm kho xuất), tiền thuê đã thu, tình trạng "
            + "state=RETURNED|NOT_RETURNED|OVERDUE; rentalType=RENT|LOAN")
    @GetMapping("/rentals")
    @RequireRoles({"ADMIN", "MANAGER", "ACCOUNTANT"})
    public ApiResponse<OperationsReportService.RentalReport> rentals(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) List<Integer> warehouseIds,
            @RequestParam(required = false) String state, @RequestParam(required = false) String rentalType) {
        return ApiResponse.ok(operations.rentals(from, to, warehouseIds, state, rentalType));
    }

    @Operation(summary = "#67 Công nợ: phải thu tiền bán (khách nợ nhiều nhất, phiếu quá hạn) + tiền thuê chưa thu, "
            + "đã trừ tiền cọc; overdueDays bỏ trống = cấu hình DEBT_OVERDUE_DAYS")
    @GetMapping("/debts")
    @RequireRoles({"ADMIN", "MANAGER", "ACCOUNTANT"})
    public ApiResponse<OperationsReportService.DebtReport> debts(
            @RequestParam(required = false) List<Integer> warehouseIds,
            @RequestParam(required = false) @Min(1) @Max(3650) Integer overdueDays,
            @RequestParam(defaultValue = "20") @Min(1) @Max(500) int limit) {
        return ApiResponse.ok(operations.debts(warehouseIds, overdueDays, limit));
    }

    @Operation(summary = "#68 So sánh kho: tồn, giá trị tồn (tại date) và doanh thu, SL xuất bán (from–to) từng kho")
    @GetMapping("/warehouses/compare")
    @RequireRoles({"ADMIN", "MANAGER", "ACCOUNTANT"})
    public ApiResponse<OperationsReportService.CompareReport> compare(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) List<Integer> warehouseIds) {
        return ApiResponse.ok(operations.compareWarehouses(date, from, to, warehouseIds));
    }

    @Operation(summary = "#69 Lịch sử điều chuyển theo kho đi / đến, sản phẩm, ngày tạo, trạng thái; kèm số phiếu "
            + "đang trên đường, quá hạn, sai lệch")
    @GetMapping("/transfers")
    @RequireRoles({"ADMIN", "MANAGER", "ACCOUNTANT"})
    public ApiResponse<OperationsReportService.TransferReport> transfers(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) List<Integer> warehouseIds,
            @RequestParam(required = false) Integer fromWarehouseId,
            @RequestParam(required = false) Integer toWarehouseId,
            @RequestParam(required = false) Integer productId,
            @RequestParam(required = false) List<String> statuses,
            @RequestParam(required = false) @Min(1) @Max(365) Integer overdueDays) {
        return ApiResponse.ok(operations.transfers(from, to, warehouseIds, fromWarehouseId, toWarehouseId, productId,
                statuses, overdueDays));
    }
}
