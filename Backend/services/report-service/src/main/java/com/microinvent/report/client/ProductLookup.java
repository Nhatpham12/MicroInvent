package com.microinvent.report.client;

import com.microinvent.common.web.ApiResponse;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Tra tên / nhóm sản phẩm ở catalog-service theo lô; catalog lỗi thì trả map rỗng (người gọi tự dùng #id). */
@Component
public class ProductLookup {

    private static final Logger log = LoggerFactory.getLogger(ProductLookup.class);

    private final CatalogClient catalog;

    public ProductLookup(CatalogClient catalog) {
        this.catalog = catalog;
    }

    public Map<Integer, CatalogClient.Product> find(Collection<Integer> ids) {
        Map<Integer, CatalogClient.Product> out = new HashMap<>();
        List<Integer> all = new ArrayList<>(new LinkedHashSet<>(ids));
        all.removeIf(java.util.Objects::isNull);
        try {
            for (int from = 0; from < all.size(); from += CatalogClient.MAX_IDS) {
                List<Integer> chunk = all.subList(from, Math.min(from + CatalogClient.MAX_IDS, all.size()));
                ApiResponse<CatalogClient.Products> res = catalog.products(new CatalogClient.Ids(chunk));
                if (res != null && res.data() != null && res.data().products() != null) {
                    res.data().products().forEach(p -> out.put(p.id(), p));
                }
            }
        } catch (RuntimeException ex) {
            log.warn("Không tra được sản phẩm ở catalog-service: {}", ex.toString());
        }
        return out;
    }
}
