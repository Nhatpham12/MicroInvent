package com.microinvent.notification.client;

import com.microinvent.common.web.ApiResponse;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/** API nội bộ của identity-service (X-Internal-Key, tenant do InternalFeignInterceptor gắn). */
@FeignClient(name = "identity-service", url = "${microinvent.clients.identity-url:}", path = "/internal/users")
public interface IdentityClient {

    /** Người dùng đang hoạt động thấy được kho (được gán kho hoặc vai trò xem mọi kho); roles null = mọi vai trò. */
    @GetMapping("/by-warehouse/{warehouseId}")
    ApiResponse<List<Recipient>> byWarehouse(@PathVariable("warehouseId") Integer warehouseId,
            @RequestParam(value = "roles", required = false) List<String> roles);

    record Recipient(Integer id, String username, String fullName, String email, String role,
            boolean allWarehouses, boolean canWrite) {
    }
}
