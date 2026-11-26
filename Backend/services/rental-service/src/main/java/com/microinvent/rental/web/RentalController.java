package com.microinvent.rental.web;

import com.microinvent.common.security.RequireRoles;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.common.web.PageRequests;
import com.microinvent.common.web.PageResponse;
import com.microinvent.rental.domain.RentalContract;
import com.microinvent.rental.service.RentalService;
import com.microinvent.rental.web.dto.RentalRequest;
import com.microinvent.rental.web.dto.RentalResponse;
import com.microinvent.rental.web.dto.RentalReturnRequest;
import com.microinvent.rental.web.dto.RentalUpdateRequest;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Cho thuê / cho mượn (SRS 3.5) – API #60–66. Quyền kho kiểm ở service (kho xuất; trả hàng theo kho nhận trả). */
@Tag(name = "Thuê / mượn")
@RestController
@RequestMapping("/api/v1/rentals")
@RequireRoles
public class RentalController {

    private static final Set<String> SORTABLE = Set.of("id", "code", "startDate", "dueDate", "createdAt", "status");
    private static final Sort DEFAULT_SORT = Sort.by(Sort.Direction.DESC, "id");
    private static final Sort DUE_SORT = Sort.by(Sort.Direction.ASC, "dueDate");

    private final RentalService service;

    public RentalController(RentalService service) {
        this.service = service;
    }

    @Operation(summary = "Danh sách phiếu thuê / mượn (lọc loại, trạng thái, kho, khách, quá hạn, ngày tạo)")
    @GetMapping
    public ApiResponse<PageResponse<RentalResponse>> list(@RequestParam(required = false) RentalContract.Type type,
            @RequestParam(required = false) RentalContract.Status status,
            @RequestParam(required = false) Integer warehouseId, @RequestParam(required = false) Integer customerId,
            @RequestParam(required = false) Boolean overdue,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String sort) {
        return ApiResponse.ok(service.list(type, status, warehouseId, customerId, overdue, from, to,
                PageRequests.of(page, size, sort, SORTABLE, DEFAULT_SORT)));
    }

    @Operation(summary = "Phiếu sắp hết hạn (còn ≤ days ngày, mặc định 7) hoặc đã quá hạn – sắp theo hạn trả")
    @GetMapping("/due-soon")
    public ApiResponse<PageResponse<RentalResponse>> dueSoon(@RequestParam(required = false) Integer days,
            @RequestParam(required = false) Integer warehouseId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String sort) {
        return ApiResponse.ok(service.dueSoon(days, warehouseId, PageRequests.of(page, size, sort, SORTABLE, DUE_SORT)));
    }

    @Operation(summary = "Lập phiếu thuê / mượn – xuất hàng ngay (trừ tồn khả dụng kho xuất); PCT- / PCM-")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @RequireRoles({"STOREKEEPER", "MANAGER", "SALES"})
    public ApiResponse<RentalResponse> create(@Valid @RequestBody RentalRequest req) {
        return ApiResponse.ok(service.create(req));
    }

    @Operation(summary = "Chi tiết phiếu + dòng hàng + lịch sử trả")
    @GetMapping("/{id}")
    public ApiResponse<RentalResponse> get(@PathVariable Integer id) {
        return ApiResponse.ok(service.get(id));
    }

    @Operation(summary = "Sửa / gia hạn: hạn trả, tiền cọc, ghi chú (phiếu còn mở)")
    @PutMapping("/{id}")
    @RequireRoles({"STOREKEEPER", "MANAGER"})
    public ApiResponse<RentalResponse> update(@PathVariable Integer id, @Valid @RequestBody RentalUpdateRequest req) {
        return ApiResponse.ok(service.update(id, req));
    }

    @Operation(summary = "Trả hàng (một phần, tại kho bất kỳ – 8.5#7); quá hạn ≥ 10 ngày tính phạt, trừ cọc; PTH-")
    @PostMapping("/{id}/returns")
    @ResponseStatus(HttpStatus.CREATED)
    @RequireRoles({"STOREKEEPER", "MANAGER"})
    public ApiResponse<RentalResponse> returnItems(@PathVariable Integer id,
            @Valid @RequestBody RentalReturnRequest req) {
        return ApiResponse.ok(service.returnItems(id, req));
    }

    @Operation(summary = "Hủy phiếu chưa trả lần nào – nhận lại toàn bộ hàng về kho xuất")
    @PostMapping("/{id}/cancel")
    @RequireRoles({"STOREKEEPER", "MANAGER"})
    public ApiResponse<RentalResponse> cancel(@PathVariable Integer id) {
        return ApiResponse.ok(service.cancel(id));
    }
}
