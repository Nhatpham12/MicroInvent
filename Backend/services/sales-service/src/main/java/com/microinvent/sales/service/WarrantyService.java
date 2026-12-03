package com.microinvent.sales.service;

import static com.microinvent.sales.service.DebtService.text;

import com.fasterxml.jackson.databind.JsonNode;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.sales.client.StockLookupClient;
import com.microinvent.sales.repository.SalesDocumentDao;
import com.microinvent.sales.web.dto.WarrantyLookupResponse;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Tra cứu bảo hành (SRS 2.3.12, API #55) – mọi vai trò, không giới hạn kho (khách mang hàng tới bất kỳ kho nào).
 * Hạn bảo hành lấy từ dòng phiếu bán lúc xuất kho (warranty_until = ngày xuất + số tháng bảo hành).
 * Không mở transaction: đọc DB từng câu, gọi inventory (Feign) không giữ kết nối DB.
 */
@Service
public class WarrantyService {

    /** Serial tối đa như phiếu nhập / xuất (VARCHAR 255). */
    static final int MAX_SERIAL = 255;

    /**
     * Ký tự không đưa vào đường dẫn /stocks/serials/{serial} của inventory được (Tomcat từ chối / cắt đường dẫn).
     * Serial có các ký tự này vẫn tra lịch sử bán trong DB, chỉ bỏ phần vị trí hiện tại.
     */
    private static final Pattern PATH_UNSAFE = Pattern.compile("[\\\\/;%?#\\s]");

    private static final Logger log = LoggerFactory.getLogger(WarrantyService.class);
    static final int PRODUCT_LIMIT = 50;

    private final SalesDocumentDao documents;
    private final StockLookupClient stock;
    private final Clock clock;

    @Autowired
    public WarrantyService(SalesDocumentDao documents, StockLookupClient stock) {
        this(documents, stock, Clock.systemDefaultZone());
    }

    WarrantyService(SalesDocumentDao documents, StockLookupClient stock, Clock clock) {
        this.documents = documents;
        this.stock = stock;
        this.clock = clock;
    }

    public WarrantyLookupResponse lookup(String serial, String productCode) {
        boolean bySerial = StringUtils.hasText(serial);
        boolean byProduct = StringUtils.hasText(productCode);
        if (bySerial == byProduct) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("serial", "Nhập đúng một trong hai: serial hoặc mã sản phẩm"));
        }
        LocalDate today = LocalDate.now(clock);
        if (bySerial) {
            String s = serial.trim();
            if (s.length() > MAX_SERIAL) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                        Map.of("serial", "Serial tối đa " + MAX_SERIAL + " ký tự"));
            }
            List<WarrantyLookupResponse.Sale> sales = toSales(documents.soldLinesBySerial(s), today, s);
            return new WarrantyLookupResponse(s, null, today, sales, currentLocation(s));
        }
        String code = productCode.trim();
        return new WarrantyLookupResponse(null, code, today,
                toSales(documents.soldLinesByProductCode(code, PRODUCT_LIMIT), today, null), null);
    }

    static List<WarrantyLookupResponse.Sale> toSales(List<SalesDocumentDao.WarrantyRow> rows, LocalDate today,
            String onlySerial) {
        List<WarrantyLookupResponse.Sale> result = new ArrayList<>();
        for (SalesDocumentDao.WarrantyRow r : rows) {
            List<String> serials = new ArrayList<>();
            if (r.serials() != null && r.serials().isArray()) {
                r.serials().forEach(n -> serials.add(n.asText()));
            }
            Boolean inWarranty = r.warrantyUntil() == null ? null : !today.isAfter(r.warrantyUntil());
            Long daysLeft = r.warrantyUntil() == null ? null : ChronoUnit.DAYS.between(today, r.warrantyUntil());
            JsonNode c = r.customer();
            JsonNode p = r.product();
            result.add(new WarrantyLookupResponse.Sale(r.slipId(), r.slipCode(), r.exportDate(), r.warehouseId(),
                    r.customerId(), text(c, "code"), text(c, "name"), text(c, "phone"), r.productId(),
                    text(p, "code"), text(p, "name"), r.qty(), onlySerial != null ? List.of(onlySerial) : serials,
                    r.warrantyMonths(), r.warrantyUntil(), inWarranty, daysLeft));
        }
        return result;
    }

    /** Vị trí serial ở inventory-service; 404 = không có trong kho; lỗi khác không làm hỏng tra cứu. */
    WarrantyLookupResponse.CurrentLocation currentLocation(String serial) {
        if (PATH_UNSAFE.matcher(serial).find()) {
            return WarrantyLookupResponse.CurrentLocation.UNAVAILABLE;
        }
        JsonNode data;
        try {
            JsonNode res = stock.bySerial(serial);
            data = res == null ? null : res.path("data");
        } catch (BusinessException ex) {
            if (ex.getCode() == ErrorCode.NOT_FOUND) {
                return WarrantyLookupResponse.CurrentLocation.NOT_FOUND;
            }
            log.warn("Tra serial {} ở inventory lỗi: {}", serial, ex.getCode());
            return WarrantyLookupResponse.CurrentLocation.UNAVAILABLE;
        } catch (RuntimeException ex) {
            log.warn("Không gọi được inventory-service tra serial {}: {}", serial, ex.toString());
            return WarrantyLookupResponse.CurrentLocation.UNAVAILABLE;
        }
        if (data == null || data.isMissingNode() || data.isNull()) {
            return WarrantyLookupResponse.CurrentLocation.NOT_FOUND;
        }
        return new WarrantyLookupResponse.CurrentLocation(true, true, text(data, "status"), integer(data,
                "warehouseId"), integer(data, "lastWarehouseId"), text(data, "currentRefType"),
                integer(data, "currentRefId"));
    }

    private static Integer integer(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.path(field).asInt() : null;
    }
}
