package com.microinvent.inventory.client;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * API nội bộ của catalog-service: lấy sản phẩm theo danh sách id trong 1 lần gọi, kể cả sản phẩm đã xóa mềm
 * (cờ {@code deleted}). Dùng để chụp snapshot sản phẩm khi lập phiếu chuyển kho.
 */
@FeignClient(name = "catalog-service", contextId = "catalogClient", url = "${microinvent.clients.catalog-url:}",
        configuration = DownstreamFeignConfig.class)
public interface CatalogClient {

    /** Trả {@code data.products[]} (id, code, name, unit, hasSerial, deleted…). */
    @PostMapping("/internal/products/batch")
    JsonNode products(@RequestBody ProductIds req);

    record ProductIds(List<Integer> ids) {
    }
}
