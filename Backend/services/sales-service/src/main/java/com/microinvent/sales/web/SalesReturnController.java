package com.microinvent.sales.web;

import com.microinvent.common.security.RequireRoles;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.common.web.PageRequests;
import com.microinvent.common.web.PageResponse;
import com.microinvent.sales.domain.SalesReturn;
import com.microinvent.sales.service.SalesReturnService;
import com.microinvent.sales.web.dto.SalesReturnRequest;
import com.microinvent.sales.web.dto.SalesReturnResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.Set;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Đổi / trả hàng đã bán (SRS 3.8) – API #67–71 (+ hủy phiếu nháp). Quyền kho theo kho nhận trả. */
@Tag(name = "Đổi trả")
@RestController
@RequestMapping("/api/v1/sales-returns")
@RequireRoles
public class SalesReturnController {

    private static final Set<String> SORTABLE = Set.of("id", "code", "createdAt", "completedAt", "status");
    private static final Sort DEFAULT_SORT = Sort.by(Sort.Direction.DESC, "id");

    private final SalesReturnService service;

    public SalesReturnController(SalesReturnService service) {
        this.service = service;
    }

    @Operation(summary = "Báo giá phí đổi / trả theo bảng 3.8 (số ngày từ lúc xuất, loại đổi) – không lưu")
    @PostMapping("/quote")
    public ApiResponse<SalesReturnResponse> quote(@Valid @RequestBody SalesReturnRequest req) {
        return ApiResponse.ok(service.quote(req));
    }

    @Operation(summary = "Lập phiếu đổi / trả (kho nhận trả bất kỳ); hàng đổi được giữ ngay – PDT-")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @RequireRoles({"STOREKEEPER", "SALES", "MANAGER"})
    public ApiResponse<SalesReturnResponse> create(@Valid @RequestBody SalesReturnRequest req) {
        return ApiResponse.ok(service.create(req));
    }

    @Operation(summary = "Danh sách phiếu đổi trả (lọc kho nhận trả, phiếu gốc, trạng thái, loại, ngày tạo)")
    @GetMapping
    public ApiResponse<PageResponse<SalesReturnResponse>> list(@RequestParam(required = false) Integer warehouseId,
            @RequestParam(required = false) Integer exportSlipId,
            @RequestParam(required = false) SalesReturn.Status status,
            @RequestParam(required = false) SalesReturn.Type type,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String sort) {
        return ApiResponse.ok(service.list(warehouseId, exportSlipId, status, type, from, to,
                PageRequests.of(page, size, sort, SORTABLE, DEFAULT_SORT)));
    }

    @Operation(summary = "Chi tiết phiếu đổi trả")
    @GetMapping("/{id}")
    public ApiResponse<SalesReturnResponse> get(@PathVariable Integer id) {
        return ApiResponse.ok(service.get(id));
    }

    @Operation(summary = "Hoàn tất: nhập hàng trả, xuất hàng đổi, ghi số hoàn / số khách trả thêm")
    @PostMapping("/{id}/complete")
    @RequireRoles({"STOREKEEPER", "MANAGER"})
    public ApiResponse<SalesReturnResponse> complete(@PathVariable Integer id) {
        return ApiResponse.ok(service.complete(id));
    }

    @Operation(summary = "Hủy phiếu nháp – hủy phiếu xuất hàng đổi, nhả hàng giữ")
    @PostMapping("/{id}/cancel")
    @RequireRoles({"STOREKEEPER", "SALES", "MANAGER"})
    public ApiResponse<SalesReturnResponse> cancel(@PathVariable Integer id) {
        return ApiResponse.ok(service.cancel(id));
    }
}
