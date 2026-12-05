package com.microinvent.sales.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.event.EventTypes;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.PageResponse;
import com.microinvent.sales.client.CatalogClient;
import com.microinvent.sales.client.InventoryClient;
import com.microinvent.sales.config.SalesReturnPolicy;
import com.microinvent.sales.domain.ExportSlip;
import com.microinvent.sales.domain.ExportSlipItem;
import com.microinvent.sales.domain.SalesReturn;
import com.microinvent.sales.domain.SalesReturnItem;
import com.microinvent.sales.repository.ExportSlipRepository;
import com.microinvent.sales.repository.SalesReturnRepository;
import com.microinvent.sales.web.dto.ExportSlipRequest;
import com.microinvent.sales.web.dto.ExportSlipResponse;
import com.microinvent.sales.web.dto.SalesReturnRequest;
import com.microinvent.sales.web.dto.SalesReturnResponse;
import com.microinvent.tenant.outbox.OutboxWriter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Đổi / trả hàng đã bán (SRS 3.8) – PDT-yyyy-nnnn.
 * <ul>
 * <li>Báo giá: số ngày từ lúc xuất → % phí theo bảng {@link SalesReturnPolicy}; giá trị hàng trả / hàng đổi gồm VAT của
 * phiếu gốc; loại tự xác định (không có hàng đổi = trả hàng; hàng đổi ≥ hàng trả = đổi ngang/cao hơn; còn lại = đổi
 * thấp hơn).</li>
 * <li>Lập phiếu (DRAFT): chốt phí; hàng đổi lập thành phiếu xuất mới tại kho nhận trả và giữ hàng luôn (thiếu → 409).</li>
 * <li>Hoàn tất: xuất hàng đổi (xác nhận + xuất phiếu mới), nhận lại hàng trả qua inventory return-in (SALES_RETURN, kho
 * bất kỳ), ghi số hoàn / số khách trả thêm, phát return.completed (thanh toán / hoàn tiền do payments ghi nhận).</li>
 * <li>Hủy (DRAFT): hủy phiếu xuất hàng đổi, nhả hàng giữ.</li>
 * </ul>
 */
@Service
@Transactional
public class SalesReturnService {

    static final String PREFIX = "PDT";
    static final String REF_TYPE = "SALES_RETURN";

    private final SalesReturnRepository returns;
    private final ExportSlipRepository slips;
    private final ExportSlipService exportSlips;
    private final InventoryClient inventory;
    private final CatalogClient catalog;
    private final OutboxWriter outbox;
    private final SalesReturnPolicy policy;
    private final Clock clock;

    public SalesReturnService(SalesReturnRepository returns, ExportSlipRepository slips, ExportSlipService exportSlips,
            InventoryClient inventory, CatalogClient catalog, OutboxWriter outbox, SalesReturnPolicy policy,
            Clock clock) {
        this.returns = returns;
        this.slips = slips;
        this.exportSlips = exportSlips;
        this.inventory = inventory;
        this.catalog = catalog;
        this.outbox = outbox;
        this.policy = policy;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ tra cứu

    @Transactional(readOnly = true)
    public PageResponse<SalesReturnResponse> list(Integer warehouseId, Integer exportSlipId, SalesReturn.Status status,
            SalesReturn.Type type, LocalDate from, LocalDate to, Pageable pageable) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "Ngày bắt đầu phải trước ngày kết thúc");
        }
        UserContext user = UserContextHolder.get();
        if (warehouseId != null) {
            ExportSlipService.checkAccess(warehouseId);
        }
        Set<Integer> ids = user.warehouseIds().stream().map(Long::intValue).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            ids = Set.of(-1); // tránh "IN ()" rỗng
        }
        return PageResponse.of(returns.search(user.allWarehouses(), ids, warehouseId, exportSlipId, status, type,
                from == null ? null : from.atStartOfDay(), to == null ? null : to.plusDays(1).atStartOfDay(), pageable)
                .map(r -> SalesReturnResponse.of(r, false)));
    }

    @Transactional(readOnly = true)
    public SalesReturnResponse get(Integer id) {
        SalesReturn r = returns.findById(id).orElseThrow(SalesReturnService::notFound);
        ExportSlipService.checkAccess(r.getReturnWarehouseId());
        return SalesReturnResponse.of(r, true);
    }

    // ------------------------------------------------------------------ báo giá / lập phiếu

    /** Tính phí đổi / trả theo bảng 3.8, không lưu gì. */
    @Transactional(readOnly = true)
    public SalesReturnResponse quote(SalesReturnRequest req) {
        return SalesReturnResponse.of(build(req, null), true);
    }

    /** Lập phiếu DRAFT, chốt phí; có hàng đổi thì lập phiếu xuất mới tại kho nhận trả và giữ hàng (thiếu → 409). */
    public SalesReturnResponse create(SalesReturnRequest req) {
        // Khóa phiếu xuất gốc tới hết transaction: 2 phiếu đổi trả cùng lúc của 1 phiếu xuất chạy tuần tự, phiếu sau
        // thấy hàng phiếu trước đã trả (không thì cả 2 cùng qua kiểm "không trả quá số đã bán").
        slips.lock(req.exportSlipId());
        SalesReturn r = build(req, null);
        r.setCode(nextCode(LocalDate.now(clock).getYear()));
        r.setReason(trimToNull(req.reason()));
        r.setCreatedBy(ExportSlipService.currentUserId());
        returns.saveAndFlush(r);
        if (req.exchangeItems() != null && !req.exchangeItems().isEmpty()) {
            ExportSlip original = slips.findById(req.exportSlipId()).orElseThrow();
            ExportSlipResponse ex = exportSlips.create(new ExportSlipRequest(req.returnWarehouseId(),
                    ExportSlip.ExportType.SALE, original.getCustomerId(), null, null, original.getVatRate(), null, null,
                    original.getSalesUserId(), "Hàng đổi cho phiếu " + r.getCode(), req.exchangeItems()));
            if (!ex.stockReserved()) {
                throw new BusinessException(ErrorCode.STOCK_NOT_ENOUGH, "Kho nhận trả không đủ hàng để đổi",
                        ex.shortages() != null && !ex.shortages().isEmpty() ? ex.shortages()
                                : Map.of("serials", ex.unavailableSerials() == null ? List.of() : ex.unavailableSerials()));
            }
            r.setNewExportSlipId(ex.id());
        }
        return SalesReturnResponse.of(r, true);
    }

    /**
     * Kiểm phiếu gốc + dòng trả, tính giá trị / phí / số hoàn. Phiếu gốc phải là phiếu bán đã xuất; không trả quá số đã
     * bán (trừ các phiếu đổi trả chưa hủy khác); serial phải thuộc phiếu gốc và chưa trả.
     */
    SalesReturn build(SalesReturnRequest req, Integer excludeId) {
        ExportSlipService.checkAccess(req.returnWarehouseId());
        ExportSlip slip = slips.findById(req.exportSlipId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy phiếu xuất gốc"));
        if (slip.getStatus() != ExportSlip.Status.EXPORTED || slip.getExportType() != ExportSlip.ExportType.SALE) {
            throw new BusinessException(ErrorCode.CONFLICT, "Chỉ đổi / trả được phiếu bán hàng đã xuất");
        }
        Map<Long, ExportSlipItem> slipItems = slip.getItems().stream()
                .collect(Collectors.toMap(ExportSlipItem::getId, i -> i));
        Map<Long, Integer> returnedQty = new HashMap<>();
        Set<String> returnedSerials = new HashSet<>();
        for (SalesReturnItem prev : returns.activeItemsOfSlip(slip.getId(), excludeId)) {
            returnedQty.merge(prev.getExportItemId(), prev.getQty(), Integer::sum);
            if (prev.getSerials() != null) {
                returnedSerials.addAll(prev.getSerials());
            }
        }

        SalesReturn r = new SalesReturn();
        r.setExportSlipId(slip.getId());
        r.setReturnWarehouseId(req.returnWarehouseId());
        BigDecimal goods = BigDecimal.ZERO;
        Set<Long> seen = new HashSet<>();
        for (SalesReturnRequest.ReturnLine l : req.items()) {
            ExportSlipItem si = slipItems.get(l.exportItemId());
            if (si == null) {
                throw invalid("items", "Dòng " + l.exportItemId() + " không thuộc phiếu xuất gốc");
            }
            if (!seen.add(l.exportItemId())) {
                throw invalid("items", "Dòng " + l.exportItemId() + " bị khai 2 lần");
            }
            String code = String.valueOf(si.getProductSnapshot().getOrDefault("code", si.getProductId()));
            int left = si.getQty() - returnedQty.getOrDefault(si.getId(), 0);
            if (l.qty() > left) {
                throw invalid("items", "Sản phẩm " + code + ": chỉ còn " + left + " có thể trả");
            }
            List<String> serials = l.serials() == null ? List.of() : l.serials().stream().map(String::trim).toList();
            if (si.getSerials() == null || si.getSerials().isEmpty()) {
                if (!serials.isEmpty()) {
                    throw invalid("serials", "Sản phẩm " + code + " không quản lý serial");
                }
            } else {
                if (serials.size() != l.qty() || new HashSet<>(serials).size() != serials.size()) {
                    throw invalid("serials", "Sản phẩm " + code + ": cần đúng " + l.qty() + " serial, không lặp");
                }
                List<String> bad = serials.stream()
                        .filter(s -> !si.getSerials().contains(s) || returnedSerials.contains(s)).toList();
                if (!bad.isEmpty()) {
                    throw invalid("serials", "Sản phẩm " + code + ": serial không thuộc phiếu gốc hoặc đã trả " + bad);
                }
            }
            SalesReturnItem i = new SalesReturnItem();
            i.setSalesReturn(r);
            i.setExportItemId(si.getId());
            i.setProductId(si.getProductId());
            i.setQty(l.qty());
            i.setUnitPrice(si.getUnitPrice());
            i.setUnitCost(si.getUnitCost());
            i.setSerials(serials.isEmpty() ? null : serials);
            i.setItemCondition(l.condition() != null ? l.condition() : SalesReturnItem.Condition.GOOD);
            r.getItems().add(i);
            goods = goods.add(si.getUnitPrice().multiply(BigDecimal.valueOf(l.qty())));
        }
        BigDecimal returnValue = withVat(goods, slip);
        BigDecimal exchangeValue = withVat(exchangeGoods(req.exchangeItems()), slip);
        boolean exchange = req.exchangeItems() != null && !req.exchangeItems().isEmpty();
        SalesReturn.Type type = !exchange ? SalesReturn.Type.RETURN
                : exchangeValue.compareTo(returnValue) >= 0 ? SalesReturn.Type.EXCHANGE_HIGHER_EQUAL
                        : SalesReturn.Type.EXCHANGE_LOWER;
        int days = (int) Math.max(0, ChronoUnit.DAYS.between(slip.getExportDate().toLocalDate(), LocalDate.now(clock)));
        BigDecimal rate = policy.rate(type, days).orElseThrow(() -> new BusinessException(ErrorCode.CONFLICT,
                "Quá thời hạn " + (type == SalesReturn.Type.RETURN ? "trả" : "đổi") + " hàng (" + days + " ngày, tối đa "
                        + policy.maxDays(type) + " ngày)"));
        BigDecimal fee = returnValue.multiply(rate).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        // khách được: giá trị hàng trả − phí; phải trả: giá trị hàng đổi
        BigDecimal balance = returnValue.subtract(fee).subtract(exchangeValue);
        r.setReturnType(type);
        r.setDaysSinceDelivery(days);
        r.setReturnValue(returnValue);
        r.setExchangeValue(exchangeValue);
        r.setFeeRate(rate);
        r.setFeeAmount(fee);
        r.setRefundAmount(balance.signum() > 0 ? balance : BigDecimal.ZERO);
        r.setAmountDue(balance.signum() < 0 ? balance.negate() : BigDecimal.ZERO);
        return r;
    }

    /** Tiền hàng đổi (chưa VAT): đơn giá nhập hoặc giá bán mặc định của sản phẩm. */
    private BigDecimal exchangeGoods(List<ExportSlipRequest.Line> lines) {
        if (lines == null || lines.isEmpty()) {
            return BigDecimal.ZERO;
        }
        List<Integer> ids = lines.stream().map(ExportSlipRequest.Line::productId).distinct().toList();
        JsonNode data = ExportSlipService.downstream(() -> catalog.products(new CatalogClient.ProductIds(ids)))
                .path("data");
        Map<Integer, JsonNode> products = new LinkedHashMap<>();
        for (JsonNode p : data.path("products")) {
            if (!p.path("deleted").asBoolean()) {
                products.put(p.path("id").asInt(), p);
            }
        }
        BigDecimal total = BigDecimal.ZERO;
        for (ExportSlipRequest.Line l : lines) {
            JsonNode p = products.get(l.productId());
            if (p == null) {
                throw invalid("exchangeItems", "Sản phẩm " + l.productId() + " không tồn tại");
            }
            BigDecimal price = l.unitPrice();
            if (price == null) {
                if (!p.hasNonNull("defaultPriceOut")) {
                    throw invalid("exchangeItems", "Sản phẩm " + p.path("code").asText()
                            + " chưa có giá bán, vui lòng nhập đơn giá");
                }
                price = p.path("defaultPriceOut").decimalValue();
            }
            total = total.add(price.multiply(BigDecimal.valueOf(l.qty())));
        }
        return total;
    }

    private static BigDecimal withVat(BigDecimal goods, ExportSlip slip) {
        BigDecimal vat = goods.multiply(slip.getVatRate().percent()).divide(BigDecimal.valueOf(100), 2,
                RoundingMode.HALF_UP);
        return goods.add(vat).setScale(2, RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------------ hoàn tất / hủy

    /** DRAFT → COMPLETED: xuất hàng đổi, nhận lại hàng trả tại kho nhận trả, phát return.completed. */
    public SalesReturnResponse complete(Integer id) {
        SalesReturn r = lock(id);
        ExportSlipService.checkAccess(r.getReturnWarehouseId());
        requireDraft(r, "hoàn tất");
        if (r.getNewExportSlipId() != null) {
            ExportSlip ex = slips.findById(r.getNewExportSlipId()).orElseThrow();
            if (ex.getStatus() == ExportSlip.Status.PENDING) {
                exportSlips.confirm(ex.getId());
            }
            if (ex.getStatus() != ExportSlip.Status.EXPORTED) {
                exportSlips.export(ex.getId());
            }
        }
        List<InventoryClient.ReturnLine> lines = r.getItems().stream()
                .map(i -> new InventoryClient.ReturnLine(i.getProductId(), i.getQty(), i.getSerials(),
                        i.getItemCondition().name(), i.getUnitCost()))
                .toList();
        ExportSlipService.downstream(() -> inventory.returnIn(REF_TYPE + ":" + id, new InventoryClient.ReturnInRequest(
                REF_TYPE, r.getReturnWarehouseId(), null, r.getExportSlipId(), id, ExportSlipService.currentUserId(),
                lines)));
        r.setStatus(SalesReturn.Status.COMPLETED);
        r.setCompletedBy(ExportSlipService.currentUserId());
        r.setCompletedAt(LocalDateTime.now(clock));
        outbox.append(EventTypes.RETURN_COMPLETED, REF_TYPE, id, completedPayload(r));
        return SalesReturnResponse.of(r, true);
    }

    /** Hủy phiếu DRAFT: hủy phiếu xuất hàng đổi (nhả hàng giữ). */
    public SalesReturnResponse cancel(Integer id) {
        SalesReturn r = lock(id);
        ExportSlipService.checkAccess(r.getReturnWarehouseId());
        requireDraft(r, "hủy");
        if (r.getNewExportSlipId() != null) {
            exportSlips.cancel(r.getNewExportSlipId());
        }
        r.setStatus(SalesReturn.Status.CANCELLED);
        return SalesReturnResponse.of(r, true);
    }

    private Map<String, Object> completedPayload(SalesReturn r) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("returnId", r.getId());
        p.put("code", r.getCode());
        p.put("returnType", r.getReturnType().name());
        p.put("exportSlipId", r.getExportSlipId());
        p.put("newExportSlipId", r.getNewExportSlipId());
        p.put("returnWarehouseId", r.getReturnWarehouseId());
        p.put("daysSinceDelivery", r.getDaysSinceDelivery());
        p.put("returnValue", r.getReturnValue());
        p.put("exchangeValue", r.getExchangeValue());
        p.put("feeRate", r.getFeeRate());
        p.put("feeAmount", r.getFeeAmount());
        p.put("refundAmount", r.getRefundAmount());
        p.put("amountDue", r.getAmountDue());
        p.put("completedAt", r.getCompletedAt().toString());
        List<Map<String, Object>> lines = new ArrayList<>();
        for (SalesReturnItem i : r.getItems()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("exportItemId", i.getExportItemId());
            m.put("productId", i.getProductId());
            m.put("qty", i.getQty());
            m.put("unitPrice", i.getUnitPrice());
            m.put("unitCost", i.getUnitCost());
            m.put("serials", i.getSerials());
            m.put("condition", i.getItemCondition().name());
            lines.add(m);
        }
        p.put("lines", lines);
        return p;
    }

    // ------------------------------------------------------------------ tiện ích

    /** PDT-yyyy-nnnn; dùng chung bảng doc_sequences với phiếu xuất (khóa dòng sequence tới hết transaction). */
    String nextCode(int year) {
        slips.nextSequence(PREFIX, year);
        return "%s-%d-%04d".formatted(PREFIX, year, slips.currentSequence(PREFIX, year));
    }

    private SalesReturn lock(Integer id) {
        return returns.lock(id).orElseThrow(SalesReturnService::notFound);
    }

    private static void requireDraft(SalesReturn r, String action) {
        if (r.getStatus() != SalesReturn.Status.DRAFT) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "Phiếu đang ở trạng thái " + r.getStatus() + ", không " + action + " được");
        }
    }

    private static String trimToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    private static BusinessException notFound() {
        return new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy phiếu đổi trả");
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                Map.of(field, message));
    }
}
