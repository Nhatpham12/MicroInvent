package com.microinvent.inventory.web;

import com.microinvent.common.alert.AlertCandidate;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.inventory.repository.ReportSourceDao;
import com.microinvent.inventory.service.InventoryAlertService;
import com.microinvent.inventory.service.TransferOverdueSettings;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** API nội bộ cho report-service: cảnh báo định kỳ (T35) và dữ liệu nguồn của read model báo cáo (T36). */
@Tag(name = "Internal – nguồn báo cáo / cảnh báo")
@RestController
@RequestMapping("/internal")
@Validated
public class InternalReportSourceController {

    private final InventoryAlertService alerts;
    private final ReportSourceDao dao;
    private final Clock clock;
    private final TransferOverdueSettings overdueSettings;

    public InternalReportSourceController(InventoryAlertService alerts, ReportSourceDao dao, Clock clock,
            TransferOverdueSettings overdueSettings) {
        this.alerts = alerts;
        this.dao = dao;
        this.clock = clock;
        this.overdueSettings = overdueSettings;
    }

    @Operation(summary = "Cảnh báo hiện có: tồn dưới ngưỡng, giữ hàng sắp hết hạn, chuyển kho quá hạn / sai lệch, "
            + "phiếu chuyển / kiểm kê chờ duyệt lâu")
    @GetMapping("/alerts")
    public ApiResponse<List<AlertCandidate>> alerts(
            @RequestParam(defaultValue = "24") @Min(1) @Max(720) int holdWithinHours,
            @RequestParam(defaultValue = "3") @Min(1) @Max(365) int transferOverdueDays,
            @RequestParam(defaultValue = "24") @Min(1) @Max(720) int pendingHours) {
        return ApiResponse.ok(alerts.collect(holdWithinHours, transferOverdueDays, pendingHours));
    }

    @Operation(summary = "Biến động tồn sau mốc (createdAt, id), tăng dần – report-service nạp fact_stock_movements")
    @GetMapping("/stock-movements/feed")
    @Transactional(readOnly = true)
    public ApiResponse<List<ReportSourceDao.MovementRow>> movements(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime since,
            @RequestParam(defaultValue = "0") @Min(0) long afterId,
            @RequestParam(defaultValue = "500") @Min(1) @Max(1000) int limit) {
        // năm ngoài khoảng hợp lý (vd 0001, 99999) làm driver / MySQL lỗi → trả 400 thay vì 500
        if (since.getYear() < 1970 || since.getYear() > 2999) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("since", "Thời điểm phải trong khoảng năm 1970–2999"));
        }
        return ApiResponse.ok(dao.movementsAfter(since, afterId, limit));
    }

    @Operation(summary = "Tồn hiện tại theo trang id – report-service chụp tồn cuối ngày (stock_snapshots)")
    @GetMapping("/stock-balances/snapshot")
    @Transactional(readOnly = true)
    public ApiResponse<List<ReportSourceDao.BalanceRow>> balances(
            @RequestParam(defaultValue = "0") @Min(0) long afterId,
            @RequestParam(defaultValue = "500") @Min(1) @Max(1000) int limit) {
        return ApiResponse.ok(dao.balancesAfter(afterId, limit));
    }

    // ------------------------------------------------------------------ API báo cáo (T45)

    @Operation(summary = "Danh mục kho (id, mã, tên, loại, trạng thái, màu) – report-service ghép tên kho vào báo cáo")
    @GetMapping("/report/warehouses")
    @Transactional(readOnly = true)
    public ApiResponse<List<ReportSourceDao.WarehouseRow>> warehouses() {
        return ApiResponse.ok(dao.warehouses());
    }

    /**
     * @param overdue đang chuyển mà đã qua ngày dự kiến (không ghi dự kiến: đi quá overdueDays ngày, mặc định cấu hình
     *                TRANSFER_OVERDUE_DAYS giống màn chuyển kho và cảnh báo TRANSFER_OVERDUE)
     */
    public record TransferReport(ReportSourceDao.TransferReportRow transfer, boolean overdue,
            List<ReportSourceDao.TransferItemRow> items) {
    }

    @Operation(summary = "Lịch sử điều chuyển (không tính nháp) kèm dòng hàng: lọc ngày tạo, kho đi / đến, trạng thái, "
            + "sản phẩm; warehouseIds = phạm vi kho của người xem (bỏ trống = mọi kho)")
    @GetMapping("/report/transfers")
    // không mở transaction: TRANSFER_OVERDUE_DAYS có thể phải hỏi identity, không giữ connection lúc chờ
    public ApiResponse<List<TransferReport>> transfers(
            @RequestParam(required = false) List<Integer> warehouseIds,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Integer fromWarehouseId,
            @RequestParam(required = false) Integer toWarehouseId,
            @RequestParam(required = false) List<String> statuses,
            @RequestParam(required = false) Integer productId,
            @RequestParam(required = false) @Min(1) @Max(365) Integer overdueDays,
            @RequestParam(defaultValue = "500") @Min(1) @Max(2000) int limit) {
        int days = overdueDays != null ? overdueDays : overdueSettings.days();
        List<ReportSourceDao.TransferReportRow> rows = dao.transferHistory(warehouseIds, from, to, fromWarehouseId,
                toWarehouseId, statuses, productId, limit);
        Map<Integer, List<ReportSourceDao.TransferItemRow>> items = dao.transferItems(
                rows.stream().map(ReportSourceDao.TransferReportRow::id).toList()).stream()
                .collect(Collectors.groupingBy(ReportSourceDao.TransferItemRow::transferId));
        LocalDateTime now = LocalDateTime.now(clock);
        return ApiResponse.ok(rows.stream().map(t -> new TransferReport(t, isOverdue(t, now, days),
                items.getOrDefault(t.id(), List.of()))).toList());
    }

    static boolean isOverdue(ReportSourceDao.TransferReportRow t, LocalDateTime now, int overdueDays) {
        if (!"IN_TRANSIT".equals(t.status())) {
            return false;
        }
        if (t.expectedDate() != null) {
            return t.expectedDate().isBefore(now.toLocalDate());
        }
        return t.shippedAt() != null && t.shippedAt().isBefore(now.minusDays(overdueDays));
    }

    @Operation(summary = "Dashboard: số phiếu / số lượng đang chuyển đến và số phiếu chuyển chờ duyệt trong phạm vi kho")
    @GetMapping("/report/transfer-counts")
    @Transactional(readOnly = true)
    public ApiResponse<ReportSourceDao.TransferCounts> transferCounts(
            @RequestParam(required = false) List<Integer> warehouseIds) {
        return ApiResponse.ok(dao.transferCounts(warehouseIds));
    }
}
