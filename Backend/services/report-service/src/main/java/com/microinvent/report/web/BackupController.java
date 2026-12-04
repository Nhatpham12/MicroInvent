package com.microinvent.report.web;

import com.microinvent.common.security.RequireRoles;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.common.web.PageResponse;
import com.microinvent.report.backup.BackupService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Sao lưu dữ liệu (API Nhật #71–72, SRS 8.2) – chỉ ADMIN. */
@Tag(name = "Backup")
@RestController
@RequestMapping("/api/v1/admin/backups")
public class BackupController {

    private final BackupService backups;

    public BackupController(BackupService backups) {
        this.backups = backups;
    }

    @Operation(summary = "#71 Lịch sử backup (mới nhất trước), lọc status=RUNNING|SUCCESS|FAILED, "
            + "triggerType=AUTO|MANUAL")
    @GetMapping
    @RequireRoles("ADMIN")
    public ApiResponse<PageResponse<BackupService.BackupView>> history(
            @RequestParam(required = false) String status, @RequestParam(required = false) String triggerType,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(backups.history(status, triggerType, page, size));
    }

    @Operation(summary = "#72 Backup thủ công: mysqldump toàn bộ database của tenant, chạy nền",
            description = "Trả 202 + bản ghi RUNNING; FE gọi lại #71 để xem kết quả. Đang có bản khác chạy → 409.")
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    @RequireRoles("ADMIN")
    public ApiResponse<BackupService.BackupView> start() {
        return ApiResponse.ok(backups.startManual());
    }
}
