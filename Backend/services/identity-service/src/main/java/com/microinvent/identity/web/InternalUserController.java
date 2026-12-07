package com.microinvent.identity.web;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.identity.repository.UserRepository;
import com.microinvent.identity.service.UserScopeService;
import com.microinvent.identity.web.dto.UserScopeResponse;
import com.microinvent.identity.web.dto.WarehouseRecipientResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Chỉ cho service khác gọi (header X-Internal-Key, kiểm bởi InternalApiKeyFilter của common-lib). */
@Tag(name = "Internal")
@RestController
@RequestMapping("/internal/users")
public class InternalUserController {

    private final UserScopeService scopeService;
    private final UserRepository users;

    public InternalUserController(UserScopeService scopeService, UserRepository users) {
        this.scopeService = scopeService;
        this.users = users;
    }

    /** Tên hiển thị của người dùng (report-service ghép tên nhân viên vào báo cáo doanh thu). */
    public record UserName(Integer id, String username, String fullName) {
    }

    public record UserIdsRequest(@NotNull @Size(max = 500) List<Integer> ids) {
    }

    @Operation(summary = "Tên người dùng theo danh sách id (tối đa 500, kể cả tài khoản đã khóa)")
    @PostMapping("/names")
    @Transactional(readOnly = true)
    public ApiResponse<List<UserName>> names(@Valid @RequestBody UserIdsRequest req) {
        return ApiResponse.ok(users.findAllById(req.ids().stream().filter(java.util.Objects::nonNull).distinct()
                .toList()).stream().map(u -> new UserName(u.getId(), u.getUsername(), u.getFullName()))
                .sorted(java.util.Comparator.comparing(UserName::id)).toList());
    }

    @Operation(summary = "Phạm vi kho + quyền của user")
    @GetMapping("/{id}/scope")
    public ApiResponse<UserScopeResponse> scope(@PathVariable Integer id) {
        return ApiResponse.ok(scopeService.scope(id));
    }

    @Operation(summary = "Người dùng của kho để gửi cảnh báo: được gán kho + vai trò xem mọi kho (?roles=MANAGER,STOREKEEPER)")
    @GetMapping("/by-warehouse/{warehouseId}")
    public ApiResponse<List<WarehouseRecipientResponse>> byWarehouse(@PathVariable Integer warehouseId,
            @RequestParam(required = false) List<String> roles) {
        return ApiResponse.ok(scopeService.recipientsOfWarehouse(warehouseId, roles));
    }
}
