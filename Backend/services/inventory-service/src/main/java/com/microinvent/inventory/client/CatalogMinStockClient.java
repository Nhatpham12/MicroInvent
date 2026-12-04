package com.microinvent.inventory.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.microinvent.common.web.ApiResponse;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;

/** Ngưỡng tồn tối thiểu chung của sản phẩm (products.min_stock ở catalog-service). */
@FeignClient(name = "catalog-service", contextId = "inventoryCatalogMinStock",
        url = "${microinvent.clients.catalog-url:}", path = "/internal/products")
public interface CatalogMinStockClient {

    @GetMapping("/min-stock")
    ApiResponse<List<MinStock>> minStock();

    @JsonIgnoreProperties(ignoreUnknown = true)
    record MinStock(Integer productId, Integer minStock) {
    }
}
