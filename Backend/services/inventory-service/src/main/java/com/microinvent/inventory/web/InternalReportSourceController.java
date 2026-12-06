package com.microinvent.inventory.web;

import com.microinvent.common.alert.AlertCandidate;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.inventory.repository.ReportSourceDao;
import com.microinvent.inventory.service.InventoryAlertService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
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

    public InternalReportSourceController(InventoryAlertService alerts, ReportSourceDao dao) {
        this.alerts = alerts;
        this.dao = dao;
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
}
