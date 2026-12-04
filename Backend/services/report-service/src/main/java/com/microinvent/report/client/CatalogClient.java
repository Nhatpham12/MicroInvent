package com.microinvent.report.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.microinvent.common.web.ApiResponse;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/** Tên / nhóm sản phẩm theo danh sách id (tối đa 500 id mỗi lần). */
@FeignClient(name = "catalog-service", contextId = "reportCatalogClient",
        url = "${microinvent.clients.catalog-url:}", path = "/internal/products")
public interface CatalogClient {

    int MAX_IDS = 500;

    @PostMapping("/batch")
    ApiResponse<Products> products(@RequestBody Ids req);

    record Ids(List<Integer> ids) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Products(List<Product> products) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Product(Integer id, String code, String name, String unit, Integer groupId, String groupCode,
            String groupName) {

        public Product(Integer id, String code, String name, Integer groupId) {
            this(id, code, name, null, groupId, null, null);
        }
    }

}
