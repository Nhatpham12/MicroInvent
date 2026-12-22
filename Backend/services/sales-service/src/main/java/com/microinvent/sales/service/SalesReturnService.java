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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

/**
 * Đổi / trả hàng đã bán (SRS 3.8) – PDT-yyyy-nnnn.
 * <ul>
 * <li>Báo giá: số ngày từ lúc xuất → % phí theo bảng {@link SalesReturnPolicy}; giá trị hàng trả / hàng đổi gồm VAT của
 * phiếu gốc; loại tự xác định (không có hàng đổi = trả hàng; hàng đổi ≥ hàng trả = đổi ngang/cao hơn; còn lại = đổi
 * thấp hơn).</li>
 * <li>Lập phiếu (DRAFT): chốt phí; hàng đổi lập thành phiếu xuất mới tại kho nhận trả và giữ hàng luôn (thiếu → 409).
 * Phiếu hàng đổi chỉ sửa / tách / hủy qua phiếu đổi trả.</li>
 * <li>Hoàn tất: xuất hàng đổi (xác nhận + xuất phiếu mới), nhận lại hàng trả qua inventory return-in (SALES_RETURN, kho
 * bất kỳ), trừ công nợ (giá trị hàng trả − phí: bù nợ phiếu gốc, dư thì bù phiếu hàng đổi, còn dư mới là tiền hoàn), phát
 * return.completed. Lỗi sau khi inventory đã đổi tồn → COMPLETING: chỉ hoàn tất lại được (khóa cố định), không hủy.</li>
 * <li>Hủy (DRAFT): hủy phiếu xuất hàng đổi, nhả hàng giữ.</li>
 * </ul>
 */
@Service
@Transactional
public class SalesReturnService {

    static final String PREFIX = "PDT";
    static final String REF_TYPE = "SALES_RETURN";
    private static final String ENTITY = "SALES_RETURN";

    private static final Logger log = LoggerFactory.getLogger(SalesReturnService.class);

    private final SalesReturnRepository returns;
    private final ExportSlipRepository slips;
    private final ExportSlipService exportSlips;
    private final InventoryClient inventory;
    private final CatalogClient catalog;
    private final OutboxWriter outbox;
    private final SalesReturnPolicy policy;
    private final Clock clock;
    private final SalesAudit audit;
    /** Transaction riêng sau khi lần hoàn tất rollback (ghi COMPLETING). */
    private final TransactionTemplate afterRollbackTx;

    public SalesReturnService(SalesReturnRepository returns, ExportSlipRepository slips, ExportSlipService exportSlips,
            InventoryClient inventory, CatalogClient catalog, OutboxWriter outbox, SalesReturnPolicy policy,
            Clock clock, PlatformTransactionManager txManager, SalesAudit audit) {
        this.audit = audit;
        this.returns = returns;
        this.slips = slips;
        this.exportSlips = exportSlips;
        this.inventory = inventory;
        this.catalog = catalog;
        this.outbox = outbox;
        this.policy = policy;
        this.clock = clock;
        this.afterRollbackTx = new TransactionTemplate(txManager);
        this.afterRollbackTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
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
        return SalesReturnResponse.of(build(req, null, exchangeGoods(req.exchangeItems())), true);
    }

    /**
     * Lập phiếu DRAFT, chốt phí; có hàng đổi thì lập phiếu xuất mới tại kho nhận trả và giữ hàng (thiếu → 409). Các lần
     * gọi catalog / inventory chạy trước khi khóa phiếu gốc và dòng doc_sequences (không giữ khóa qua Feign).
     * READ COMMITTED: lần kiểm sau khi khóa phải thấy phiếu đổi trả vừa commit của request khác (REPEATABLE READ thì
     * vẫn đọc snapshot từ lần kiểm trước khi khóa).
     */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public SalesReturnResponse create(SalesReturnRequest req) {
        BigDecimal exchangeGoods = exchangeGoods(req.exchangeItems());
        build(req, null, exchangeGoods); // kiểm trước khi giữ hàng đổi
        Integer exchangeSlipId = null;
        if (req.exchangeItems() != null && !req.exchangeItems().isEmpty()) {
            ExportSlip original = slips.findById(req.exportSlipId()).orElseThrow();
            ExportSlipResponse ex = exportSlips.create(new ExportSlipRequest(req.returnWarehouseId(),
                    ExportSlip.ExportType.SALE, original.getCustomerId(), null, null, original.getVatRate(), null, null,
                    original.getSalesUserId(), "Hàng đổi cho phiếu xuất " + original.getCode(), req.exchangeItems()));
            if (!ex.stockReserved()) {
                throw new BusinessException(ErrorCode.STOCK_NOT_ENOUGH, "Kho nhận trả không đủ hàng để đổi",
                        ex.shortages() != null && !ex.shortages().isEmpty() ? ex.shortages()
                                : Map.of("serials", ex.unavailableSerials() == null ? List.of() : ex.unavailableSerials()));
            }
            exchangeSlipId = ex.id();
        }
        // Khóa phiếu xuất gốc tới hết transaction rồi kiểm lại: 2 phiếu đổi trả cùng lúc của 1 phiếu xuất chạy tuần tự,
        // phiếu sau thấy hàng phiếu trước đã trả (không thì cả 2 cùng qua kiểm "không trả quá số đã bán"). Lỗi ở đây
        // thì phiếu hàng đổi rollback và tự nhả hàng giữ.
        slips.lock(req.exportSlipId());
        SalesReturn r = build(req, null, exchangeGoods);
        r.setCode(nextCode(LocalDate.now(clock).getYear()));
        r.setReason(trimToNull(req.reason()));
        r.setCreatedBy(ExportSlipService.currentUserId());
        r.setNewExportSlipId(exchangeSlipId);
        returns.saveAndFlush(r);
        if (exchangeSlipId != null) {
            slips.findById(exchangeSlipId).orElseThrow().setNote("Hàng đổi cho phiếu " + r.getCode());
        }
        audit.record("CREATE", ENTITY, r.getId(), r.getReturnWarehouseId(), null, snapshot(r));
        return SalesReturnResponse.of(r, true);
    }

    /**
     * Kiểm phiếu gốc + dòng trả, tính giá trị / phí / số hoàn. Phiếu gốc phải là phiếu bán đã xuất; không trả quá số đã
     * bán (trừ các phiếu đổi trả chưa hủy khác); serial phải thuộc phiếu gốc và chưa trả. {@code exchangeGoods}: tiền
     * hàng đổi chưa VAT (tính trước bằng {@link #exchangeGoods}, không gọi catalog ở đây).
     */
    SalesReturn build(SalesReturnRequest req, Integer excludeId, BigDecimal exchangeGoods) {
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
        BigDecimal exchangeValue = withVat(exchangeGoods, slip);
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

    /**
     * DRAFT / COMPLETING → COMPLETED: xuất hàng đổi, nhận lại hàng trả tại kho nhận trả, trừ công nợ, phát
     * return.completed. Khóa gọi inventory cố định nên hoàn tất lại sau lỗi không trừ / cộng tồn 2 lần.
     */
    public SalesReturnResponse complete(Integer id) {
        SalesReturn r = lock(id);
        ExportSlipService.checkAccess(r.getReturnWarehouseId());
        if (r.getStatus() != SalesReturn.Status.DRAFT && r.getStatus() != SalesReturn.Status.COMPLETING) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "Phiếu đang ở trạng thái " + r.getStatus() + ", không hoàn tất được");
        }
        AtomicBoolean stockTouched = new AtomicBoolean();
        markCompletingOnRollback(id, stockTouched);
        ExportSlip exchange = null;
        if (r.getNewExportSlipId() != null) {
            exchange = slips.findById(r.getNewExportSlipId()).orElseThrow();
            if (exchange.getStatus() == ExportSlip.Status.PENDING) {
                exportSlips.confirm(exchange.getId());
            }
            if (exchange.getStatus() != ExportSlip.Status.EXPORTED) {
                Integer exchangeId = exchange.getId();
                stockChange(stockTouched, () -> exportSlips.export(exchangeId));
            }
        }
        List<InventoryClient.ReturnLine> lines = r.getItems().stream()
                .map(i -> new InventoryClient.ReturnLine(i.getProductId(), i.getQty(), i.getSerials(),
                        i.getItemCondition().name(), i.getUnitCost()))
                .toList();
        InventoryClient.ReturnInRequest request = new InventoryClient.ReturnInRequest(REF_TYPE,
                r.getReturnWarehouseId(), null, r.getExportSlipId(), id, ExportSlipService.currentUserId(), lines);
        stockChange(stockTouched, () -> ExportSlipService.downstream(() -> inventory.returnIn(returnKey(r), request)));
        applyCredit(r, exchange);
        SalesReturn.Status oldStatus = r.getStatus();
        r.setStatus(SalesReturn.Status.COMPLETED);
        r.setCompletedBy(ExportSlipService.currentUserId());
        r.setCompletedAt(LocalDateTime.now(clock));
        outbox.append(EventTypes.RETURN_COMPLETED, REF_TYPE, id,
                completedPayload(r, slips.findById(r.getExportSlipId()).orElseThrow()));
        audit.record("COMPLETE", ENTITY, id, r.getReturnWarehouseId(), SalesAudit.snapshot("status", oldStatus),
                snapshot(r));
        return SalesReturnResponse.of(r, true);
    }

    /** Gọi đổi tồn ở inventory; xong (hoặc hết thời gian chờ – không biết đã làm chưa) thì đánh dấu đã đổi tồn. */
    private static void stockChange(AtomicBoolean touched, Runnable call) {
        try {
            call.run();
        } catch (BusinessException ex) {
            if (ex.getCode() == ErrorCode.SERVICE_UNAVAILABLE) {
                touched.set(true);
            }
            throw ex;
        }
        touched.set(true);
    }

    /**
     * Lần hoàn tất rollback sau khi inventory đã xuất hàng đổi / nhận hàng trả → ghi COMPLETING (transaction riêng):
     * không cho hủy nữa (hủy chỉ nhả hàng giữ, hàng đã xuất sẽ mất khỏi kho không chứng từ), chỉ cho hoàn tất lại.
     */
    private void markCompletingOnRollback(Integer id, AtomicBoolean stockTouched) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK || !stockTouched.get()) {
                    return;
                }
                try {
                    afterRollbackTx.executeWithoutResult(st -> returns.markCompleting(id));
                } catch (RuntimeException ex) {
                    log.error("Phiếu đổi trả {}: tồn kho đã đổi nhưng không ghi được COMPLETING: {}", id, ex.getMessage());
                }
            }
        });
    }

    /**
     * Trừ công nợ: khách được giá trị hàng trả − phí. Bù nợ còn lại của phiếu gốc trước, dư thì bù phiếu hàng đổi, còn dư
     * nữa (khách đã trả tiền phiếu gốc) mới là tiền hoàn thật. refundAmount / amountDue ghi lại theo số thật lúc hoàn tất.
     */
    private void applyCredit(SalesReturn r, ExportSlip exchange) {
        BigDecimal credit = r.getReturnValue().subtract(r.getFeeAmount()).max(BigDecimal.ZERO);
        ExportSlip original = slips.lock(r.getExportSlipId()).orElseThrow();
        credit = credit.subtract(addCredit(original, credit));
        BigDecimal due = BigDecimal.ZERO;
        if (exchange != null) {
            credit = credit.subtract(addCredit(exchange, credit));
            due = outstanding(exchange);
        }
        r.setRefundAmount(credit);
        r.setAmountDue(due);
    }

    /** Cộng tối đa {@code credit} vào giảm trừ của phiếu (không quá số còn nợ), cập nhật payment_status; trả số đã dùng. */
    private static BigDecimal addCredit(ExportSlip s, BigDecimal credit) {
        BigDecimal used = credit.min(outstanding(s));
        if (used.signum() > 0) {
            s.setReturnedCredit(s.getReturnedCredit().add(used));
            s.setPaymentStatus(ExportSlip.PaymentStatus.valueOf(
                    PaymentService.paymentStatus(s.getTotalAmount(), s.getPaidAmount(), s.getReturnedCredit())));
        }
        return used;
    }

    private static BigDecimal outstanding(ExportSlip s) {
        return s.getTotalAmount().subtract(s.getPaidAmount()).subtract(s.getReturnedCredit()).max(BigDecimal.ZERO);
    }

    /**
     * Khóa cố định của lần nhận hàng trả. Kèm thời điểm tạo phiếu: DB sales tạo lại / khôi phục thì id lặp lại, khóa chỉ
     * theo id sẽ trùng khóa cũ còn trong Redis.
     */
    static String returnKey(SalesReturn r) {
        String created = r.getCreatedAt() == null ? "" : ":" + r.getCreatedAt().toEpochSecond(java.time.ZoneOffset.UTC);
        return REF_TYPE + ":" + r.getId() + created;
    }

    /** Hủy phiếu DRAFT: hủy phiếu xuất hàng đổi (nhả hàng giữ). COMPLETING (đã đổi tồn) → 409, chỉ hoàn tất lại. */
    public SalesReturnResponse cancel(Integer id) {
        SalesReturn r = lock(id);
        ExportSlipService.checkAccess(r.getReturnWarehouseId());
        if (r.getStatus() == SalesReturn.Status.COMPLETING) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "Phiếu đang hoàn tất dở (kho đã xuất / nhận hàng), không hủy được – hãy bấm hoàn tất lại");
        }
        requireDraft(r, "hủy");
        r.setStatus(SalesReturn.Status.CANCELLED);
        returns.flush(); // phiếu hàng đổi hết là "hàng đổi của phiếu còn mở" → hủy được ở dưới
        if (r.getNewExportSlipId() != null) {
            exportSlips.cancel(r.getNewExportSlipId());
        }
        audit.record("CANCEL", ENTITY, id, r.getReturnWarehouseId(),
                SalesAudit.snapshot("status", SalesReturn.Status.DRAFT),
                SalesAudit.snapshot("code", r.getCode(), "status", r.getStatus()));
        return SalesReturnResponse.of(r, true);
    }

    /** Ảnh chụp cho nhật ký: mã, trạng thái, phiếu xuất gốc, loại, phí, hoàn tiền, các dòng trả. */
    private static Map<String, Object> snapshot(SalesReturn r) {
        return SalesAudit.snapshot("code", r.getCode(), "status", r.getStatus(), "exportSlipId", r.getExportSlipId(),
                "returnType", r.getReturnType(), "returnValue", r.getReturnValue(), "exchangeValue",
                r.getExchangeValue(), "feeAmount", r.getFeeAmount(), "refundAmount", r.getRefundAmount(),
                "amountDue", r.getAmountDue(), "newExportSlipId", r.getNewExportSlipId(), "lines",
                r.getItems().stream().map(i -> SalesAudit.snapshot("productId", i.getProductId(), "qty", i.getQty(),
                        "serials", SalesAudit.serials(i.getSerials()), "condition", i.getItemCondition())).toList());
    }

    /**
     * Payload theo Docs/api/report-events.md (report-service ghi REFUND + RETURN_FEE): warehouseId / customerId /
     * salesUserId lấy từ phiếu bán gốc để doanh thu bị trừ đúng kho, khách, nhân viên đã bán; returnDate = ngày hoàn tất.
     */
    static Map<String, Object> completedPayload(SalesReturn r, ExportSlip original) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("returnId", r.getId());
        p.put("code", r.getCode());
        p.put("returnType", r.getReturnType().name());
        p.put("exportSlipId", r.getExportSlipId());
        p.put("warehouseId", original.getWarehouseId());
        p.put("customerId", original.getCustomerId());
        p.put("salesUserId", original.getSalesUserId());
        p.put("returnDate", r.getCompletedAt().toLocalDate().toString());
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
