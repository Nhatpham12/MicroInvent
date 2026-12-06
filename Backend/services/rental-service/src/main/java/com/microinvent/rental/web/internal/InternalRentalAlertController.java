package com.microinvent.rental.web.internal;

import com.microinvent.common.alert.AlertCandidate;
import com.microinvent.common.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * API nội bộ cho report-service (T35): hợp đồng thuê / mượn sắp đến hạn trả (trong {@code dueWarningDays} ngày,
 * RENT_DUE_WARNING_DAYS) hoặc đã quá hạn mà chưa trả hết. Chỉ đọc bảng rental_contracts (nghiệp vụ thuê ở W7).
 */
@Tag(name = "Internal – cảnh báo")
@RestController
@RequestMapping("/internal/alerts")
@Validated
public class InternalRentalAlertController {

    static final List<String> ROLES = List.of("MANAGER", "SALES", "STOREKEEPER");

    private final JdbcTemplate jdbc;

    public InternalRentalAlertController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Operation(summary = "Hợp đồng thuê / mượn sắp hết hạn hoặc quá hạn chưa trả")
    @GetMapping
    public ApiResponse<List<AlertCandidate>> alerts(
            @RequestParam(defaultValue = "7") @Min(0) @Max(365) int dueWarningDays) {
        return ApiResponse.ok(jdbc.query("""
                SELECT id, code, rental_type, warehouse_id, due_date, CURDATE() AS today,
                       JSON_UNQUOTE(JSON_EXTRACT(customer_snapshot, '$.name')) AS customer_name
                  FROM rental_contracts
                 WHERE status IN ('ACTIVE', 'PARTIAL_RETURNED', 'OVERDUE')
                   AND due_date <= CURDATE() + INTERVAL ? DAY
                 ORDER BY due_date, id
                """, InternalRentalAlertController::candidate, dueWarningDays));
    }

    static AlertCandidate candidate(ResultSet rs, int i) throws SQLException {
        String code = rs.getString("code");
        boolean loan = "LOAN".equals(rs.getString("rental_type"));
        LocalDate due = rs.getDate("due_date").toLocalDate();
        LocalDate today = rs.getDate("today").toLocalDate();
        String customer = rs.getString("customer_name");
        String kind = loan ? "mượn" : "thuê";
        boolean overdue = due.isBefore(today);
        String type = overdue ? "RENT_OVERDUE" : loan ? "LOAN_DUE" : "RENT_DUE";
        String title = (overdue ? "Quá hạn trả hàng " : "Sắp hết hạn ") + kind + ": " + code
                + (customer == null ? "" : " – " + customer);
        String message = overdue
                ? "Hợp đồng " + kind + " " + code + " quá hạn " + ChronoUnit.DAYS.between(due, today)
                        + " ngày (hạn " + due + ") nhưng chưa trả hết hàng."
                : "Hợp đồng " + kind + " " + code + " hết hạn ngày " + due + ".";
        return new AlertCandidate(type, rs.getInt("warehouse_id"), "RENTAL", rs.getInt("id"), null, title, message,
                ROLES);
    }
}
