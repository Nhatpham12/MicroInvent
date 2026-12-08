package com.microinvent.report.web;

import com.microinvent.common.security.RequireRoles;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.export.ExportJobService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Xuất báo cáo ra file (API Nhật #74–76, SRS 3.7). Tạo job → hỏi trạng thái (FE poll 1–2 giây) → tải file.
 * Quyền xuất từng loại báo cáo = quyền xem báo cáo đó; job và file chỉ người tạo (hoặc ADMIN) xem / tải được.
 */
@Tag(name = "Xuất file báo cáo")
@RestController
@RequestMapping("/api/v1/reports/exports")
public class ExportController {

    private final ExportJobService exports;

    public ExportController(ExportJobService exports) {
        this.exports = exports;
    }

    @Operation(summary = "#74 Tạo job xuất báo cáo .xlsx / .pdf",
            description = "Body: {reportType: inventory|import-export|revenue|profit|rentals|debts|warehouse-compare|"
                    + "transfers, format: xlsx|pdf, params: {cùng tên query param của API báo cáo, vd from, to, "
                    + "warehouseIds, groupBy, period, by…}}. Trả 202 + job QUEUED; mỗi người tối đa 3 job đang chạy.")
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    @RequireRoles
    public ApiResponse<ExportJobService.JobView> create(@RequestBody ExportJobService.CreateRequest req) {
        return ApiResponse.ok(exports.create(req));
    }

    @Operation(summary = "Các job xuất gần đây của tôi (mới nhất trước)")
    @GetMapping
    @RequireRoles
    public ApiResponse<List<ExportJobService.JobView>> mine(@RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(exports.mine(limit));
    }

    @Operation(summary = "#75 Trạng thái job (QUEUED / RUNNING / DONE / FAILED / EXPIRED) + link tải khi DONE")
    @GetMapping("/{jobId}")
    @RequireRoles
    public ApiResponse<ExportJobService.JobView> get(@PathVariable long jobId) {
        return ApiResponse.ok(exports.get(jobId));
    }

    @Operation(summary = "#76 Tải file đã xuất (FE gọi bằng fetch kèm token rồi lưu blob)")
    @GetMapping("/{jobId}/download")
    @RequireRoles
    public ResponseEntity<Resource> download(@PathVariable long jobId) {
        ExportJobService.Download d = exports.download(jobId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(d.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(d.fileName()).build()
                                .toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .body(new FileSystemResource(d.path()));
    }
}
