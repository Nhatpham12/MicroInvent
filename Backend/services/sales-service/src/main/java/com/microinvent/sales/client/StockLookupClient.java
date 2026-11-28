package com.microinvent.sales.client;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/** Tra cứu serial ở inventory-service (vị trí hiện tại) cho tra cứu bảo hành; Feign chuyển tiếp người dùng hiện tại. */
@FeignClient(name = "inventory-service", contextId = "stockLookupClient",
        url = "${microinvent.clients.inventory-url:}", configuration = DownstreamFeignConfig.class)
public interface StockLookupClient {

    /** {@code data}: serial, productId, warehouseId, status (IN_STOCK, IN_TRANSIT, RENTED, SOLD…), lịch sử. */
    @GetMapping("/api/v1/stocks/serials/{serial}")
    JsonNode bySerial(@PathVariable("serial") String serial);
}
