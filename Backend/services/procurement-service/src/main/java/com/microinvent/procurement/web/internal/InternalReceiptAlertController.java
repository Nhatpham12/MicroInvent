package com.microinvent.procurement.web.internal;

import com.microinvent.common.alert.AlertCandidate;
import com.microinvent.common.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** API nội bộ cho report-service (T35): phiếu nhập nháp chờ xác nhận quá lâu. Chỉ đọc. */
@Tag(name = "Internal – cảnh báo")
@RestController
@RequestMapping("/internal/alerts")
@Validated
public class InternalReceiptAlertController {

    static final List<String> APPROVER_ROLES = List.of("ADMIN", "MANAGER", "STOREKEEPER");

    private final JdbcTemplate jdbc;

    public InternalReceiptAlertController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Operation(summary = "Phiếu nhập DRAFT chưa xác nhận quá pendingHours giờ (tính từ lần sửa cuối)")
    @GetMapping
    public ApiResponse<List<AlertCandidate>> alerts(
            @RequestParam(defaultValue = "24") @Min(1) @Max(720) int pendingHours) {
        return ApiResponse.ok(jdbc.query("""
                SELECT id, code, warehouse_id FROM goods_receipts
                 WHERE status = 'DRAFT' AND updated_at < NOW() - INTERVAL ? HOUR
                 ORDER BY id
                """, (rs, i) -> new AlertCandidate("APPROVAL_PENDING", rs.getInt(3), "RECEIPT", rs.getInt(1), null,
                "Phiếu nhập chờ xác nhận: " + rs.getString(2),
                "Phiếu nhập " + rs.getString(2) + " còn ở trạng thái nháp quá " + pendingHours + " giờ.",
                APPROVER_ROLES), pendingHours));
    }
}
