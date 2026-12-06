package com.microinvent.report.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.microinvent.common.web.ApiResponse;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Dữ liệu nguồn của read model (T36) ở inventory-service. */
@FeignClient(name = "inventory-service", contextId = "reportInventoryFeed",
        url = "${microinvent.clients.inventory-url:}", path = "/internal")
public interface InventoryFeedClient {

    @GetMapping("/stock-movements/feed")
    ApiResponse<List<Movement>> movements(@RequestParam("since") String since, @RequestParam("afterId") long afterId,
            @RequestParam("limit") int limit);

    @GetMapping("/stock-balances/snapshot")
    ApiResponse<List<Balance>> balances(@RequestParam("afterId") long afterId, @RequestParam("limit") int limit);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Movement(Long id, Integer productId, Integer warehouseId, Long stockItemId, String movementType,
            String refType, Integer refId, int qtyChange, BigDecimal unitCost, Integer supplierId, Integer userId,
            LocalDateTime createdAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Balance(Long id, Integer productId, Integer warehouseId, int qtyOnHand, int qtyHold, int qtyDamaged,
            int qtyInTransitIn, int qtyRentedLoaned, BigDecimal avgCost) {
    }
}
