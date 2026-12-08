package com.microinvent.inventory.web;

import com.microinvent.common.security.RequireRoles;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.common.web.PageRequests;
import com.microinvent.common.web.PageResponse;
import com.microinvent.inventory.domain.Stocktake;
import com.microinvent.inventory.service.StocktakeService;
import com.microinvent.inventory.web.dto.StocktakeItemsRequest;
import com.microinvent.inventory.web.dto.StocktakeRequest;
import com.microinvent.inventory.web.dto.StocktakeView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Set;
import org.springframework.data.domain.Sort;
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

/** Kiểm kê (SRS 3.6) – API #72–78. Quyền kho kiểm ở service theo kho của phiếu. */
@Tag(name = "Kiểm kê")
@RestController
@RequestMapping("/api/v1/stocktakes")
@RequireRoles({"ADMIN", "MANAGER", "STOREKEEPER"})
public class StocktakeController {

    private static final Set<String> SORTABLE = Set.of("id", "code", "status", "startedAt", "completedAt",
            "createdAt");
    private static final Sort DEFAULT_SORT = Sort.by(Sort.Direction.DESC, "id");

    private final StocktakeService service;

    public StocktakeController(StocktakeService service) {
        this.service = service;
    }

    @Operation(summary = "Danh sách phiếu kiểm kê (lọc kho, trạng thái)")
    @GetMapping
    public ApiResponse<PageResponse<StocktakeView>> list(@RequestParam(required = false) Integer warehouseId,
            @RequestParam(required = false) Stocktake.Status status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String sort) {
        return ApiResponse.ok(service.list(warehouseId, status, PageRequests.of(page, size, sort, SORTABLE,
                DEFAULT_SORT)));
    }

    @Operation(summary = "Lập phiếu kiểm kê – chụp tồn, tùy chọn khóa giao dịch kho; mã PKK-yyyy-nnnn")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @RequireRoles({"STOREKEEPER", "MANAGER"})
    public ApiResponse<StocktakeView> create(@Valid @RequestBody StocktakeRequest req) {
        return ApiResponse.ok(service.create(req));
    }

    @Operation(summary = "Chi tiết phiếu + chênh lệch")
    @GetMapping("/{id}")
    public ApiResponse<StocktakeView> get(@PathVariable Integer id) {
        return ApiResponse.ok(service.get(id));
    }

    @Operation(summary = "Nhập số lượng thực tế / serial quét được → COUNTING")
    @PutMapping("/{id}/items")
    @RequireRoles("STOREKEEPER")
    public ApiResponse<StocktakeView> updateItems(@PathVariable Integer id,
            @Valid @RequestBody StocktakeItemsRequest req) {
        return ApiResponse.ok(service.updateItems(id, req));
    }

    @Operation(summary = "Gửi duyệt → PENDING_APPROVAL (mọi dòng phải đã đếm)")
    @PostMapping("/{id}/submit")
    @RequireRoles("STOREKEEPER")
    public ApiResponse<StocktakeView> submit(@PathVariable Integer id) {
        return ApiResponse.ok(service.submit(id));
    }

    @Operation(summary = "Duyệt → điều chỉnh tồn (nhật ký ADJUST), mở khóa kho → COMPLETED")
    @PostMapping("/{id}/approve")
    @RequireRoles("MANAGER")
    public ApiResponse<StocktakeView> approve(@PathVariable Integer id) {
        return ApiResponse.ok(service.approve(id));
    }

    @Operation(summary = "Hủy phiếu chưa duyệt, mở khóa kho → CANCELLED")
    @PostMapping("/{id}/cancel")
    @RequireRoles({"STOREKEEPER", "MANAGER"})
    public ApiResponse<StocktakeView> cancel(@PathVariable Integer id) {
        return ApiResponse.ok(service.cancel(id));
    }
}
