package com.microinvent.inventory.web;

import com.microinvent.common.security.RequireRoles;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.common.web.PageRequests;
import com.microinvent.common.web.PageResponse;
import com.microinvent.inventory.domain.StockTransfer;
import com.microinvent.inventory.service.TransferPdfService;
import com.microinvent.inventory.service.TransferService;
import com.microinvent.inventory.web.dto.TransferReceiveRequest;
import com.microinvent.inventory.web.dto.TransferRejectRequest;
import com.microinvent.inventory.web.dto.TransferRequest;
import com.microinvent.inventory.web.dto.TransferResolveRequest;
import com.microinvent.inventory.web.dto.TransferShipRequest;
import com.microinvent.inventory.web.dto.TransferView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.Set;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Chuyển kho 8 trạng thái (SRS 3.10.5) – API #47–59. Quyền kho kiểm ở service: thao tác bên xuất theo kho nguồn,
 * nhận / sai lệch / đóng phiếu theo kho đích; xem phiếu khi có quyền ở 1 trong 2 kho.
 */
@Tag(name = "Chuyển kho")
@RestController
@RequestMapping("/api/v1/transfers")
@RequireRoles
public class TransferController {

    private static final Set<String> SORTABLE = Set.of("id", "code", "status", "createdAt", "shippedAt",
            "expectedDate", "receivedAt");
    private static final Sort DEFAULT_SORT = Sort.by(Sort.Direction.DESC, "id");

    private final TransferService service;
    private final TransferPdfService pdf;

    public TransferController(TransferService service, TransferPdfService pdf) {
        this.service = service;
        this.pdf = pdf;
    }

    @Operation(summary = "Danh sách phiếu chuyển (direction=out|in theo kho đang làm việc, trạng thái, kho, quá hạn, ngày tạo)")
    @GetMapping
    public ApiResponse<PageResponse<TransferView>> list(@RequestParam(required = false) String direction,
            @RequestParam(required = false) StockTransfer.Status status,
            @RequestParam(required = false) Integer warehouseId,
            @RequestParam(required = false) Boolean overdue,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String sort) {
        return ApiResponse.ok(service.list(direction, status, warehouseId, overdue, from, to,
                PageRequests.of(page, size, sort, SORTABLE, DEFAULT_SORT)));
    }

    @Operation(summary = "Tạo phiếu nháp (kho nguồn ≠ kho đích) – mã PCK-yyyy-nnnn")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @RequireRoles({"STOREKEEPER", "MANAGER"})
    public ApiResponse<TransferView> create(@Valid @RequestBody TransferRequest req) {
        return ApiResponse.ok(service.create(req));
    }

    @Operation(summary = "Chi tiết phiếu chuyển (kèm dòng hàng, sai lệch)")
    @GetMapping("/{id}")
    public ApiResponse<TransferView> get(@PathVariable Integer id) {
        return ApiResponse.ok(service.get(id));
    }

    @Operation(summary = "Sửa phiếu (chỉ khi DRAFT)")
    @PutMapping("/{id}")
    @RequireRoles({"STOREKEEPER", "MANAGER"})
    public ApiResponse<TransferView> update(@PathVariable Integer id, @Valid @RequestBody TransferRequest req) {
        return ApiResponse.ok(service.update(id, req));
    }

    @Operation(summary = "Gửi duyệt → PENDING, giữ hàng kho nguồn (dưới ngưỡng duyệt → APPROVED luôn)")
    @PostMapping("/{id}/submit")
    @RequireRoles({"STOREKEEPER", "MANAGER"})
    public ApiResponse<TransferView> submit(@PathVariable Integer id) {
        return ApiResponse.ok(service.submit(id));
    }

    @Operation(summary = "Duyệt → APPROVED")
    @PostMapping("/{id}/approve")
    @RequireRoles("MANAGER")
    public ApiResponse<TransferView> approve(@PathVariable Integer id) {
        return ApiResponse.ok(service.approve(id));
    }

    @Operation(summary = "Từ chối → DRAFT, nhả hàng giữ")
    @PostMapping("/{id}/reject")
    @RequireRoles("MANAGER")
    public ApiResponse<TransferView> reject(@PathVariable Integer id, @Valid @RequestBody TransferRejectRequest req) {
        return ApiResponse.ok(service.reject(id, req));
    }

    @Operation(summary = "Xác nhận xuất → IN_TRANSIT; trừ tồn kho nguồn, cộng hàng đang chuyển đến kho đích (8.5#3)")
    @PostMapping("/{id}/ship")
    @RequireRoles({"STOREKEEPER", "MANAGER"})
    public ApiResponse<TransferView> ship(@PathVariable Integer id,
            @Valid @RequestBody(required = false) TransferShipRequest req) {
        return ApiResponse.ok(service.ship(id, req));
    }

    @Operation(summary = "Kho đích xác nhận nhận → RECEIVED, hoặc DISCREPANCY nếu thiếu / hỏng / thừa (UC-005, 8.5#4)")
    @PostMapping("/{id}/receive")
    @RequireRoles({"STOREKEEPER", "MANAGER"})
    public ApiResponse<TransferView> receive(@PathVariable Integer id,
            @Valid @RequestBody TransferReceiveRequest req) {
        return ApiResponse.ok(service.receive(id, req));
    }

    @Operation(summary = "Xử lý sai lệch – gửi bổ sung / ghi nhận mất-hỏng / hoàn về kho nguồn")
    @PostMapping("/{id}/discrepancies/{dId}/resolve")
    @RequireRoles("MANAGER")
    public ApiResponse<TransferView> resolve(@PathVariable Integer id, @PathVariable Integer dId,
            @Valid @RequestBody TransferResolveRequest req) {
        return ApiResponse.ok(service.resolve(id, dId, req));
    }

    @Operation(summary = "Đóng phiếu → COMPLETED (mọi sai lệch đã xử lý)")
    @PostMapping("/{id}/complete")
    @RequireRoles("MANAGER")
    public ApiResponse<TransferView> complete(@PathVariable Integer id) {
        return ApiResponse.ok(service.complete(id));
    }

    @Operation(summary = "Hủy (chỉ trước khi xuất), nhả hàng giữ (8.5#9)")
    @PostMapping("/{id}/cancel")
    @RequireRoles({"STOREKEEPER", "MANAGER"})
    public ApiResponse<TransferView> cancel(@PathVariable Integer id) {
        return ApiResponse.ok(service.cancel(id));
    }

    @Operation(summary = "In biên bản bàn giao nội bộ (PDF)")
    @GetMapping("/{id}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable Integer id) {
        TransferPdfService.Pdf file = pdf.render(id);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.inline().filename(file.code() + ".pdf").build().toString())
                .body(file.content());
    }
}
