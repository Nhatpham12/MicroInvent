package com.microinvent.report.report;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.client.CatalogClient;
import com.microinvent.report.client.ProductLookup;
import com.microinvent.report.client.ReportSourceClients;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Ghép mã / tên vào báo cáo: sản phẩm, NCC, khách (catalog), kho (inventory), nhân viên (identity). Service nguồn lỗi
 * thì trả map rỗng – báo cáo vẫn có số liệu, chỉ thiếu tên (FE hiện #id).
 */
@Component
public class NameLookup {

    private static final Logger log = LoggerFactory.getLogger(NameLookup.class);
    static final int MAX_IDS = 500;

    /** Mã + tên hiển thị của một đối tượng trong báo cáo. */
    public record Name(String code, String name) {
    }

    private final ProductLookup products;
    private final ReportSourceClients.CatalogPartners partners;
    private final ReportSourceClients.Inventory inventory;
    private final ReportSourceClients.Users users;

    public NameLookup(ProductLookup products, ReportSourceClients.CatalogPartners partners,
            ReportSourceClients.Inventory inventory, ReportSourceClients.Users users) {
        this.products = products;
        this.partners = partners;
        this.inventory = inventory;
        this.users = users;
    }

    public Map<Integer, CatalogClient.Product> products(Collection<Integer> ids) {
        return ids.isEmpty() ? Map.of() : products.find(ids);
    }

    public Map<Integer, ReportSourceClients.Warehouse> warehouses() {
        Map<Integer, ReportSourceClients.Warehouse> m = new HashMap<>();
        try {
            ApiResponse<List<ReportSourceClients.Warehouse>> res = inventory.warehouses();
            if (res != null && res.data() != null) {
                res.data().forEach(w -> m.put(w.id(), w));
            }
        } catch (RuntimeException ex) {
            log.warn("Không lấy được danh mục kho ở inventory-service: {}", ex.toString());
        }
        return m;
    }

    public Map<Integer, Name> suppliers(Collection<Integer> ids) {
        return partnerNames(ids, true);
    }

    public Map<Integer, Name> customers(Collection<Integer> ids) {
        return partnerNames(ids, false);
    }

    private Map<Integer, Name> partnerNames(Collection<Integer> ids, boolean supplier) {
        Map<Integer, Name> m = new HashMap<>();
        try {
            for (List<Integer> chunk : chunks(ids)) {
                ApiResponse<ReportSourceClients.Partners> res = partners.partners(supplier
                        ? new ReportSourceClients.PartnerIds(chunk, List.of())
                        : new ReportSourceClients.PartnerIds(List.of(), chunk));
                if (res == null || res.data() == null) {
                    continue;
                }
                List<ReportSourceClients.Partner> list = supplier ? res.data().suppliers() : res.data().customers();
                if (list != null) {
                    list.forEach(x -> m.put(x.id(), new Name(x.code(), x.name())));
                }
            }
        } catch (RuntimeException ex) {
            log.warn("Không tra được {} ở catalog-service: {}", supplier ? "NCC" : "khách hàng", ex.toString());
        }
        return m;
    }

    public Map<Integer, Name> users(Collection<Integer> ids) {
        Map<Integer, Name> m = new HashMap<>();
        try {
            for (List<Integer> chunk : chunks(ids)) {
                ApiResponse<List<ReportSourceClients.UserName>> res = users.names(new ReportSourceClients.Ids(chunk));
                if (res != null && res.data() != null) {
                    res.data().forEach(u -> m.put(u.id(), new Name(u.username(), u.fullName())));
                }
            }
        } catch (RuntimeException ex) {
            log.warn("Không tra được tên nhân viên ở identity-service: {}", ex.toString());
        }
        return m;
    }

    static List<List<Integer>> chunks(Collection<Integer> ids) {
        List<Integer> all = new ArrayList<>(new LinkedHashSet<>(ids));
        all.removeIf(Objects::isNull);
        List<List<Integer>> out = new ArrayList<>();
        for (int from = 0; from < all.size(); from += MAX_IDS) {
            out.add(all.subList(from, Math.min(from + MAX_IDS, all.size())));
        }
        return out;
    }
}
