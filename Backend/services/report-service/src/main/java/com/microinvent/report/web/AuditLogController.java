package com.microinvent.report.web;

import com.microinvent.common.security.RequireRoles;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.common.web.PageResponse;
import com.microinvent.report.audit.AuditLogQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Nhật ký thao tác (API Nhật #73, SRS 3.1.2). */
@Tag(name = "Nhật ký thao tác")
@RestController
@RequestMapping("/api/v1/audit-logs")
public class AuditLogController {

    private final AuditLogQueryService audit;

    public AuditLogController(AuditLogQueryService audit) {
        this.audit = audit;
    }

    @Operation(summary = "#73 Tra cứu nhật ký: ai, thao tác gì, tại kho nào, khi nào",
            description = "Lọc theo from/to (yyyy-MM-dd, gồm 2 đầu), userId, username (đầu chuỗi), warehouseIds, "
                    + "service, action (CREATE, UPDATE, CONFIRM…), entity (PRODUCT, RECEIPT…), entityId. Mới nhất "
                    + "trước (sort=asc để đảo). MANAGER chỉ thấy nhật ký của kho được gán.")
    @GetMapping
    @RequireRoles({"ADMIN", "MANAGER"})
    public ApiResponse<PageResponse<AuditLogQueryService.AuditLogView>> search(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Integer userId, @RequestParam(required = false) String username,
            @RequestParam(required = false) List<Integer> warehouseIds,
            @RequestParam(required = false) String service, @RequestParam(required = false) String action,
            @RequestParam(required = false) String entity, @RequestParam(required = false) String entityId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String sort) {
        return ApiResponse.ok(audit.search(new AuditLogQueryService.Filter(from, to, userId, username, warehouseIds,
                service, action, entity, entityId), page, size, sort));
    }

    @Operation(summary = "Chi tiết một dòng nhật ký (dữ liệu trước / sau)")
    @GetMapping("/{id}")
    @RequireRoles({"ADMIN", "MANAGER"})
    public ApiResponse<AuditLogQueryService.AuditLogView> get(@PathVariable long id) {
        return ApiResponse.ok(audit.get(id));
    }
}
