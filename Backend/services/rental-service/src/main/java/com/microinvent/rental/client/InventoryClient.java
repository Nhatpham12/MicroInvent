package com.microinvent.rental.client;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

/** API nội bộ của inventory-service (refType RENTAL, refId = id phiếu thuê); mọi lệnh đổi tồn kèm Idempotency-Key. */
@FeignClient(name = "inventory-service", contextId = "inventoryClient", url = "${microinvent.clients.inventory-url:}",
        configuration = DownstreamFeignConfig.class)
public interface InventoryClient {

    /** Giữ đủ mọi dòng hoặc không giữ dòng nào (thiếu → 409 STOCK_NOT_ENOUGH). */
    @PostMapping("/internal/stock/reserve")
    JsonNode reserve(@RequestHeader("Idempotency-Key") String key, @RequestBody ReserveRequest req);

    /** Trừ tồn thực theo hàng đang giữ (RENT / LOAN → cộng qty_rented_loaned); trả giá vốn từng sản phẩm. */
    @PostMapping("/internal/stock/commit")
    JsonNode commit(@RequestHeader("Idempotency-Key") String key, @RequestBody CommitRequest req);

    /** Nhả hàng đang giữ (khi commit lỗi). */
    @PostMapping("/internal/stock/release")
    JsonNode release(@RequestHeader("Idempotency-Key") String key, @RequestBody ReleaseRequest req);

    /** Nhận lại hàng thuê tại kho bất kỳ (refType RENTAL_RETURN). */
    @PostMapping("/internal/stock/return-in")
    JsonNode returnIn(@RequestHeader("Idempotency-Key") String key, @RequestBody ReturnInRequest req);

    record ReserveRequest(Integer warehouseId, String refType, Integer refId, Integer userId, Integer customerId,
            LocalDateTime expiresAt, List<ReserveLine> lines) {
    }

    record ReserveLine(Integer productId, int qty, List<String> serials) {
    }

    record CommitRequest(String refType, Integer refId, Integer userId, String movementType) {
    }

    record ReleaseRequest(String refType, Integer refId) {
    }

    record ReturnInRequest(String refType, Integer warehouseId, Integer originWarehouseId, Integer sourceRefId,
            Integer refId, Integer userId, List<ReturnLine> lines) {
    }

    record ReturnLine(Integer productId, int qty, List<String> serials, String condition, BigDecimal unitCost) {
    }
}
