package com.microinvent.rental.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.event.EventTypes;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.PageResponse;
import com.microinvent.rental.client.CatalogClient;
import com.microinvent.rental.client.InventoryClient;
import com.microinvent.rental.domain.RentalContract;
import com.microinvent.rental.domain.RentalItem;
import com.microinvent.rental.domain.RentalReturn;
import com.microinvent.rental.domain.RentalReturnItem;
import com.microinvent.rental.repository.RentalContractRepository;
import com.microinvent.rental.repository.RentalReturnRepository;
import com.microinvent.rental.web.dto.RentalRequest;
import com.microinvent.rental.web.dto.RentalResponse;
import com.microinvent.rental.web.dto.RentalReturnRequest;
import com.microinvent.rental.web.dto.RentalUpdateRequest;
import com.microinvent.tenant.outbox.OutboxWriter;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

/**
 * Cho thuê / cho mượn (SRS 3.5, 8.5#7). Tồn kho đi qua API nội bộ của inventory-service kèm Idempotency-Key:
 * <ul>
 * <li>Lập phiếu: giữ hàng (reserve, refType RENTAL) rồi trừ tồn ngay (commit RENT / LOAN → qty_rented_loaned); phiếu
 * không lưu được sau đó thì hoàn tồn (chưa trừ → nhả hàng giữ, đã trừ → nhận lại về kho xuất).</li>
 * <li>Trả hàng: một phần hoặc toàn bộ, tại kho bất kỳ (return-in, refType RENTAL_RETURN); quá hạn từ
 * {@code penalty-grace-days} (10) ngày trở lên thì phạt = số ngày quá hạn × giá thuê/ngày × số lượng trả, trừ vào cọc
 * còn lại.</li>
 * <li>Hủy: chỉ khi chưa trả lần nào – nhận lại toàn bộ hàng về kho xuất (ghi 1 phiếu trả, không phạt).</li>
 * <li>Tiền thuê theo ngày thực: mỗi lượt trả chốt SL × giá/ngày × số ngày từ ngày bắt đầu tới ngày trả (không quá
 * hạn trả, tối thiểu 1 ngày) – trả sớm chỉ trả tiền những ngày đã thuê. total_rent = Σ tiền đã chốt.</li>
 * </ul>
 */
@Service
@Transactional
public class RentalService {

    static final String REF_TYPE = "RENTAL";
    static final String RETURN_REF_TYPE = "RENTAL_RETURN";
    static final String RETURN_PREFIX = "PTH";
    static final int IN_FLIGHT_POLLS = 20;
    static final long IN_FLIGHT_POLL_MS = 500;

    private static final Logger log = LoggerFactory.getLogger(RentalService.class);

    private final RentalContractRepository contracts;
    private final RentalReturnRepository returns;
    private final InventoryClient inventory;
    private final CatalogClient catalog;
    private final OutboxWriter outbox;
    private final Clock clock;
    private final int penaltyGraceDays;
    private final int dueSoonDays;
    private final int maxBackdateDays;
    private final RentalAudit audit;

    public RentalService(RentalContractRepository contracts, RentalReturnRepository returns,
            InventoryClient inventory, CatalogClient catalog, OutboxWriter outbox, Clock clock,
            @Value("${microinvent.rental.penalty-grace-days:10}") int penaltyGraceDays,
            @Value("${microinvent.rental.due-soon-days:7}") int dueSoonDays,
            @Value("${microinvent.rental.max-backdate-days:7}") int maxBackdateDays, RentalAudit audit) {
        this.audit = audit;
        this.contracts = contracts;
        this.returns = returns;
        this.inventory = inventory;
        this.catalog = catalog;
        this.outbox = outbox;
        this.clock = clock;
        this.penaltyGraceDays = penaltyGraceDays;
        this.dueSoonDays = dueSoonDays;
        this.maxBackdateDays = maxBackdateDays;
    }

    // ------------------------------------------------------------------ tra cứu

    @Transactional(readOnly = true)
    public PageResponse<RentalResponse> list(RentalContract.Type type, RentalContract.Status status,
            Integer warehouseId, Integer customerId, Boolean overdue, LocalDate from, LocalDate to, Pageable pageable) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "Ngày bắt đầu phải trước ngày kết thúc");
        }
        LocalDate today = today();
        return search(type, status, warehouseId, customerId, Boolean.TRUE.equals(overdue) ? today : null,
                from == null ? null : from.atStartOfDay(), to == null ? null : to.plusDays(1).atStartOfDay(), pageable);
    }

    /** Phiếu còn mở có hạn trả trong {@code days} ngày tới (mặc định due-soon-days) hoặc đã quá hạn. */
    @Transactional(readOnly = true)
    public PageResponse<RentalResponse> dueSoon(Integer days, Integer warehouseId, Pageable pageable) {
        int d = days == null ? dueSoonDays : days;
        if (d < 0 || d > 365) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "days phải trong khoảng 0–365");
        }
        return search(null, null, warehouseId, null, today().plusDays(d + 1L), null, null, pageable);
    }

    private PageResponse<RentalResponse> search(RentalContract.Type type, RentalContract.Status status,
            Integer warehouseId, Integer customerId, LocalDate dueBefore, java.time.LocalDateTime createdFrom,
            java.time.LocalDateTime createdTo, Pageable pageable) {
        UserContext user = UserContextHolder.get();
        if (warehouseId != null) {
            checkAccess(warehouseId);
        }
        Set<Integer> ids = user.warehouseIds().stream().map(Long::intValue).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            ids = Set.of(-1); // tránh "IN ()" rỗng
        }
        LocalDate today = today();
        return PageResponse.of(contracts.search(user.allWarehouses(), ids, warehouseId, type, status, customerId,
                dueBefore, createdFrom, createdTo, pageable).map(c -> RentalResponse.of(c, today, false)));
    }

    @Transactional(readOnly = true)
    public RentalResponse get(Integer id) {
        RentalContract c = contracts.findById(id).orElseThrow(RentalService::notFound);
        checkRead(c);
        return RentalResponse.of(c, today(), true);
    }

    // ------------------------------------------------------------------ lập phiếu

    /** Lập phiếu và xuất hàng ngay: giữ đủ mọi dòng ở kho xuất (thiếu → 409 STOCK_NOT_ENOUGH) rồi trừ tồn. */
    public RentalResponse create(RentalRequest req) {
        checkAccess(req.warehouseId());
        LocalDate today = today();
        LocalDate start = req.startDate() != null ? req.startDate() : today;
        if (start.isAfter(today)) {
            throw invalid("startDate", "Ngày bắt đầu không được sau hôm nay (hàng rời kho khi lập phiếu)");
        }
        if (!req.dueDate().isAfter(start)) {
            throw invalid("dueDate", "Hạn trả phải sau ngày bắt đầu");
        }
        Map<Integer, JsonNode> products = loadProducts(req.items());
        checkLines(req, products);

        RentalContract c = new RentalContract();
        c.setRentalType(req.rentalType());
        c.setCode(tempCode()); // số thật lấy sau khi trừ tồn: dòng doc_sequences không bị khóa trong lúc gọi inventory
        c.setWarehouseId(req.warehouseId());
        c.setCustomerId(req.customerId());
        c.setCustomerSnapshot(loadCustomer(req.customerId()));
        c.setStartDate(start);
        c.setDueDate(req.dueDate());
        c.setDepositAmount(req.depositAmount() != null ? req.depositAmount() : BigDecimal.ZERO);
        c.setNote(trimToNull(req.note()));
        c.setCreatedBy(currentUserId());
        for (RentalRequest.RentalLine l : req.items()) {
            JsonNode p = products.get(l.productId());
            RentalItem i = new RentalItem();
            i.setContract(c);
            i.setProductId(l.productId());
            i.setProductSnapshot(snapshot(p));
            i.setQty(l.qty());
            i.setDailyRate(req.rentalType() == RentalContract.Type.LOAN ? BigDecimal.ZERO
                    : l.dailyRate() != null ? l.dailyRate() : p.path("defaultRentPricePerDay").decimalValue());
            i.setSerials(l.serials() == null || l.serials().isEmpty() ? null
                    : l.serials().stream().map(String::trim).toList());
            c.getItems().add(i);
        }
        checkContractRent(c);
        contracts.saveAndFlush(c); // cần id phiếu làm refId khi giữ hàng

        Integer id = c.getId();
        String key = contractKey(c);
        AtomicBoolean committed = new AtomicBoolean();
        undoStockOnRollback(c, key, committed);
        InventoryClient.ReserveRequest reserve = new InventoryClient.ReserveRequest(c.getWarehouseId(), REF_TYPE, id,
                currentUserId(), c.getCustomerId(), null, c.getItems().stream()
                        .map(i -> new InventoryClient.ReserveLine(i.getProductId(), i.getQty(), i.getSerials()))
                        .toList());
        inventoryCall(() -> inventory.reserve(key + ":reserve", reserve));
        InventoryClient.CommitRequest commit = new InventoryClient.CommitRequest(REF_TYPE, id, currentUserId(),
                c.getRentalType().name());
        JsonNode result;
        try {
            result = inventoryCall(() -> inventory.commit(key + ":commit", commit));
        } catch (BusinessException ex) {
            if (ex.getCode() == ErrorCode.SERVICE_UNAVAILABLE) {
                // Gọi lại hết số lần chờ mà vẫn không biết kết quả: chỉ nhả được hàng giữ. Nếu thật ra kho đã trừ thì
                // hàng nằm ở "đang cho thuê" mà không có phiếu → cần đối chiếu tay.
                log.error("Phiếu thuê {} (kho {}): không biết inventory đã trừ tồn hay chưa (khóa {}:commit), chỉ nhả "
                        + "hàng giữ. Kiểm tra nhật ký kho refType RENTAL, refId {}; đã trừ thì nhận lại hàng bằng tay",
                        id, c.getWarehouseId(), key, id);
            }
            throw ex;
        }
        committed.set(true);
        Map<Integer, BigDecimal> unitCost = new HashMap<>();
        for (JsonNode u : result.path("data").path("unitCosts")) {
            unitCost.put(u.path("productId").asInt(), u.path("unitCost").decimalValue());
        }
        c.getItems().forEach(i -> i.setUnitCost(unitCost.get(i.getProductId())));
        c.setCode(nextCode(req.rentalType() == RentalContract.Type.RENT ? "PCT" : "PCM", today.getYear()));
        outbox.append(EventTypes.RENTAL_CREATED, REF_TYPE, id, createdPayload(c));
        audit.record("CREATE", REF_TYPE, id, c.getWarehouseId(), null, snapshot(c));
        return RentalResponse.of(c, today, true);
    }

    /**
     * Phiếu mới không lưu được sau khi đã gọi inventory (commit DB lỗi, lấy số phiếu lỗi…) → hoàn lại tồn theo id phiếu:
     * đã trừ tồn thì nhận lại toàn bộ hàng về kho xuất (return-in, khóa cố định), chưa trừ thì nhả hàng giữ. Không thì
     * hàng nằm ở "đang cho thuê" / bị giữ mãi cho một phiếu không tồn tại.
     */
    private void undoStockOnRollback(RentalContract c, String key, AtomicBoolean committed) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        Integer id = c.getId();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK) {
                    return;
                }
                try {
                    if (committed.get()) {
                        // refId = id phiếu thuê (không có phiếu trả nào cho lần hoàn này)
                        inventory.returnIn(key + ":compensate", new InventoryClient.ReturnInRequest(RETURN_REF_TYPE,
                                c.getWarehouseId(), c.getWarehouseId(), id, id, currentUserId(), c.getItems().stream()
                                        .map(i -> new InventoryClient.ReturnLine(i.getProductId(), i.getQty(),
                                                i.getSerials(), RentalReturnItem.Condition.GOOD.name(), i.getUnitCost()))
                                        .toList()));
                    } else {
                        inventory.release(key + ":release", new InventoryClient.ReleaseRequest(REF_TYPE, id));
                    }
                } catch (RuntimeException ex) {
                    log.error("Phiếu thuê {} không lưu được, hoàn tồn ở inventory lỗi ({}): {}", id,
                            committed.get() ? "nhận lại hàng" : "nhả hàng giữ", ex.toString());
                }
            }
        });
    }

    /** RENT: giá thuê/ngày phải có (nhập hoặc mặc định của sản phẩm); LOAN: không nhận giá thuê; quy tắc serial. */
    static void checkLines(RentalRequest req, Map<Integer, JsonNode> products) {
        Set<String> seen = new HashSet<>();
        for (RentalRequest.RentalLine l : req.items()) {
            JsonNode p = products.get(l.productId());
            String code = p.path("code").asText();
            if (req.rentalType() == RentalContract.Type.LOAN && l.dailyRate() != null && l.dailyRate().signum() > 0) {
                throw invalid("dailyRate", "Phiếu mượn không tính tiền thuê (sản phẩm " + code + ")");
            }
            if (req.rentalType() == RentalContract.Type.RENT && l.dailyRate() == null
                    && !p.hasNonNull("defaultRentPricePerDay")) {
                throw invalid("dailyRate", "Sản phẩm " + code + " chưa có giá thuê mặc định, vui lòng nhập giá thuê/ngày");
            }
            int count = l.serials() == null ? 0 : l.serials().size();
            if (p.path("hasSerial").asBoolean() && count != l.qty()) {
                throw invalid("serials", "Sản phẩm " + code + " có serial: cần đúng " + l.qty() + " serial");
            }
            if (!p.path("hasSerial").asBoolean() && count > 0) {
                throw invalid("serials", "Sản phẩm " + code + " không quản lý serial");
            }
            if (l.serials() != null) {
                for (String s : l.serials()) {
                    if (!seen.add(s.trim())) {
                        throw invalid("serials", "Serial bị lặp trong phiếu: " + s.trim());
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ sửa / gia hạn

    /**
     * Gia hạn / đổi hạn trả, tiền cọc, ghi chú khi phiếu còn mở. Hạn mới chỉ đổi số ngày tính tiền của phần chưa trả
     * (phần đã trả giữ tiền thuê đã chốt lúc trả).
     */
    public RentalResponse update(Integer id, RentalUpdateRequest req) {
        RentalContract c = lock(id);
        checkAccess(c.getWarehouseId());
        requireOpen(c, "sửa");
        Map<String, Object> before = editable(c);
        if (req.dueDate() != null) {
            if (!req.dueDate().isAfter(c.getStartDate())) {
                throw invalid("dueDate", "Hạn trả phải sau ngày bắt đầu");
            }
            c.getReturns().stream().map(RentalReturn::getReturnDate).max(LocalDate::compareTo).ifPresent(last -> {
                if (req.dueDate().isBefore(last)) {
                    throw invalid("dueDate", "Hạn trả không được trước ngày đã trả hàng gần nhất (" + last + ")");
                }
            });
            c.setDueDate(req.dueDate());
            checkContractRent(c);
        }
        if (req.depositAmount() != null) {
            if (req.depositAmount().compareTo(c.getDepositDeducted()) < 0) {
                throw invalid("depositAmount", "Tiền cọc không được nhỏ hơn số đã trừ vào tiền phạt ("
                        + c.getDepositDeducted().toPlainString() + ")");
            }
            c.setDepositAmount(req.depositAmount());
        }
        if (req.note() != null) {
            c.setNote(trimToNull(req.note()));
        }
        audit.record("UPDATE", REF_TYPE, id, c.getWarehouseId(), before, editable(c));
        return RentalResponse.of(c, today(), true);
    }

    // ------------------------------------------------------------------ trả hàng

    /** Trả một phần / toàn bộ tại kho bất kỳ (8.5#7); tính phạt quá hạn, trừ cọc. */
    public RentalResponse returnItems(Integer id, RentalReturnRequest req) {
        RentalContract c = lock(id);
        checkAccess(req.returnWarehouseId());
        requireOpen(c, "trả hàng");
        LocalDate today = today();
        LocalDate date = req.returnDate() != null ? req.returnDate() : today;
        if (date.isAfter(today) || date.isBefore(c.getStartDate())) {
            throw invalid("returnDate", "Ngày trả phải trong khoảng từ ngày bắt đầu thuê đến hôm nay");
        }
        if (date.isBefore(today)) {
            checkBackdate(date, today, req.note());
        }
        Map<Long, RentalItem> itemById = c.getItems().stream()
                .collect(Collectors.toMap(RentalItem::getId, i -> i));
        Set<Long> seen = new HashSet<>();
        for (RentalReturnRequest.ReturnLine l : req.items()) {
            RentalItem i = itemById.get(l.rentalItemId());
            if (i == null) {
                throw invalid("items", "Dòng " + l.rentalItemId() + " không thuộc phiếu");
            }
            if (!seen.add(l.rentalItemId())) {
                throw invalid("items", "Dòng " + l.rentalItemId() + " bị khai 2 lần");
            }
            checkReturnLine(i, l);
        }
        RentalContract.Status oldStatus = c.getStatus();
        RentalReturn r = doReturn(c, req.returnWarehouseId(), date, trimToNull(req.note()), req.items(), false);
        audit.record("RETURN", REF_TYPE, id, req.returnWarehouseId(), RentalAudit.snapshot("status", oldStatus),
                RentalAudit.snapshot("code", c.getCode(), "status", c.getStatus(), "returnId", r.getId(),
                        "returnCode", r.getCode(), "returnDate", r.getReturnDate().toString(), "overdueDays",
                        r.getOverdueDays(), "penaltyAmount", r.getPenaltyAmount(), "depositDeducted",
                        r.getDepositDeducted(), "lines", req.items().stream().map(l -> RentalAudit.snapshot(
                                "rentalItemId", l.rentalItemId(), "qty", l.qty(), "serials", RentalAudit.serials(l.serials())))
                                .toList()));
        return RentalResponse.of(c, today, true);
    }

    /**
     * Ghi trả lùi ngày làm giảm / mất tiền phạt quá hạn → chỉ MANAGER (403), lùi tối đa {@code max-backdate-days} ngày,
     * bắt buộc ghi lý do.
     */
    private void checkBackdate(LocalDate date, LocalDate today, String note) {
        if (!UserContextHolder.get().hasRole("MANAGER")) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ quản lý được ghi nhận trả hàng với ngày trước hôm nay");
        }
        if (ChronoUnit.DAYS.between(date, today) > maxBackdateDays) {
            throw invalid("returnDate", "Chỉ được ghi lùi ngày trả tối đa " + maxBackdateDays + " ngày");
        }
        if (!StringUtils.hasText(note)) {
            throw invalid("note", "Ghi trả lùi ngày cần ghi chú lý do");
        }
    }

    private static void checkReturnLine(RentalItem i, RentalReturnRequest.ReturnLine l) {
        String code = String.valueOf(i.getProductSnapshot().getOrDefault("code", i.getProductId()));
        if (l.qty() > i.remaining()) {
            throw invalid("items", "Sản phẩm " + code + ": chỉ còn " + i.remaining() + " chưa trả");
        }
        List<String> serials = l.serials() == null ? List.of() : l.serials().stream().map(String::trim).toList();
        if (i.getSerials() == null) {
            if (!serials.isEmpty()) {
                throw invalid("serials", "Sản phẩm " + code + " không quản lý serial");
            }
            return;
        }
        if (serials.size() != l.qty() || new HashSet<>(serials).size() != serials.size()) {
            throw invalid("serials", "Sản phẩm " + code + ": cần đúng " + l.qty() + " serial, không lặp");
        }
        List<String> returned = i.getReturnedSerials() == null ? List.of() : i.getReturnedSerials();
        List<String> invalid = serials.stream().filter(s -> !i.getSerials().contains(s) || returned.contains(s))
                .toList();
        if (!invalid.isEmpty()) {
            throw invalid("serials", "Sản phẩm " + code + ": serial không thuộc phiếu hoặc đã trả " + invalid);
        }
    }

    /**
     * Ghi phiếu trả (PTH-), cập nhật số đã trả + trạng thái + tiền thuê, rồi mới gọi inventory nhận lại hàng (bước
     * cuối: lỗi ghi DB không còn xảy ra sau khi tồn đã đổi). {@code cancelling = true} khi hủy phiếu: không phạt, tiền
     * thuê 0, trạng thái CANCELLED.
     */
    private RentalReturn doReturn(RentalContract c, Integer warehouseId, LocalDate date, String note,
            List<RentalReturnRequest.ReturnLine> lines, boolean cancelling) {
        Map<Long, RentalItem> itemById = c.getItems().stream()
                .collect(Collectors.toMap(RentalItem::getId, i -> i));
        int overdueDays = (int) Math.max(0, ChronoUnit.DAYS.between(c.getDueDate(), date));
        BigDecimal penalty = BigDecimal.ZERO;
        if (!cancelling && overdueDays >= penaltyGraceDays) {
            for (RentalReturnRequest.ReturnLine l : lines) {
                penalty = penalty.add(itemById.get(l.rentalItemId()).getDailyRate()
                        .multiply(BigDecimal.valueOf((long) l.qty() * overdueDays)));
            }
        }
        checkAmount("returnDate", "Tổng tiền phạt", c.getPenaltyAmount().add(penalty));
        BigDecimal depositLeft = c.getDepositAmount().subtract(c.getDepositDeducted());
        BigDecimal deducted = penalty.min(depositLeft.max(BigDecimal.ZERO));
        long days = c.rentDays(date); // trả sớm chỉ tính tới ngày trả; trả trễ tính tới hạn, phần quá hạn là phạt
        int seq = c.getReturns().size() + 1;

        RentalReturn r = new RentalReturn();
        r.setContract(c);
        r.setCode(tempCode()); // số thật lấy sau khi gọi inventory
        r.setReturnWarehouseId(warehouseId);
        r.setReturnDate(date);
        r.setOverdueDays(overdueDays);
        r.setPenaltyAmount(penalty);
        r.setDepositDeducted(deducted);
        r.setNote(note);
        r.setReceivedBy(currentUserId());
        for (RentalReturnRequest.ReturnLine l : lines) {
            RentalItem i = itemById.get(l.rentalItemId());
            RentalReturnItem ri = new RentalReturnItem();
            ri.setRentalReturn(r);
            ri.setRentalItemId(l.rentalItemId());
            ri.setQty(l.qty());
            ri.setRentAmount(cancelling ? BigDecimal.ZERO
                    : i.getDailyRate().multiply(BigDecimal.valueOf((long) l.qty() * days)));
            ri.setSerials(l.serials() == null || l.serials().isEmpty() ? null
                    : l.serials().stream().map(String::trim).toList());
            ri.setItemCondition(l.condition() != null ? l.condition() : RentalReturnItem.Condition.GOOD);
            r.getItems().add(ri);
        }
        // persist trực tiếp: save(contract) là merge – phiếu trả mới sẽ thành bản sao, r không có id
        returns.saveAndFlush(r); // cần id phiếu trả làm refId cho inventory
        c.getReturns().add(r);

        for (RentalReturnItem ri : r.getItems()) {
            RentalItem i = itemById.get(ri.getRentalItemId());
            i.setReturnedQty(i.getReturnedQty() + ri.getQty());
            if (ri.getSerials() != null) {
                List<String> returned = new ArrayList<>(i.getReturnedSerials() == null ? List.of()
                        : i.getReturnedSerials());
                returned.addAll(ri.getSerials());
                i.setReturnedSerials(returned);
            }
        }
        c.setPenaltyAmount(c.getPenaltyAmount().add(penalty));
        c.setDepositDeducted(c.getDepositDeducted().add(deducted));
        boolean all = c.getItems().stream().allMatch(i -> i.remaining() == 0);
        c.setStatus(cancelling ? RentalContract.Status.CANCELLED
                : all ? RentalContract.Status.RETURNED : RentalContract.Status.PARTIAL_RETURNED);
        recalcRent(c);
        contracts.flush(); // lỗi ràng buộc DB (nếu có) báo ở đây, trước khi tồn kho đổi

        Integer returnId = r.getId();
        List<InventoryClient.ReturnLine> stockLines = r.getItems().stream().map(ri -> {
            RentalItem i = itemById.get(ri.getRentalItemId());
            return new InventoryClient.ReturnLine(i.getProductId(), ri.getQty(), ri.getSerials(),
                    ri.getItemCondition().name(), i.getUnitCost());
        }).toList();
        // Khóa cố định theo phiếu + lượt trả thứ mấy + nội dung: bấm lại sau khi lần trước lỗi lúc commit DB (inventory
        // đã nhận hàng) thì không nhận lần 2; nội dung khác thì là lượt trả khác.
        String key = RETURN_REF_TYPE + ":" + c.getId() + epoch(c) + ":" + seq + ":"
                + Integer.toHexString((warehouseId + ":" + stockLines).hashCode());
        InventoryClient.ReturnInRequest request = new InventoryClient.ReturnInRequest(RETURN_REF_TYPE, warehouseId,
                c.getWarehouseId(), c.getId(), returnId, currentUserId(), stockLines);
        inventoryCall(() -> inventory.returnIn(key, request));

        r.setCode(nextCode(RETURN_PREFIX, today().getYear()));
        outbox.append(EventTypes.RENTAL_RETURNED, REF_TYPE, c.getId(), returnedPayload(c, r));
        return r;
    }

    // ------------------------------------------------------------------ hủy

    /** Hủy phiếu chưa trả lần nào: nhận lại toàn bộ hàng về kho xuất (không phạt), trạng thái CANCELLED. */
    public RentalResponse cancel(Integer id) {
        RentalContract c = lock(id);
        checkAccess(c.getWarehouseId());
        if (c.getStatus() != RentalContract.Status.ACTIVE || !c.getReturns().isEmpty()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Chỉ hủy được phiếu chưa trả hàng lần nào");
        }
        List<RentalReturnRequest.ReturnLine> all = c.getItems().stream()
                .map(i -> new RentalReturnRequest.ReturnLine(i.getId(), i.getQty(), i.getSerials(),
                        RentalReturnItem.Condition.GOOD))
                .toList();
        doReturn(c, c.getWarehouseId(), today(), "Hủy phiếu – nhận lại toàn bộ hàng", all, true);
        audit.record("CANCEL", REF_TYPE, id, c.getWarehouseId(),
                RentalAudit.snapshot("status", RentalContract.Status.ACTIVE),
                RentalAudit.snapshot("code", c.getCode(), "status", c.getStatus()));
        return RentalResponse.of(c, today(), true);
    }

    // ------------------------------------------------------------------ nhật ký thao tác

    private static Map<String, Object> snapshot(RentalContract c) {
        return RentalAudit.snapshot("code", c.getCode(), "status", c.getStatus(), "rentalType", c.getRentalType(),
                "warehouseId", c.getWarehouseId(), "customerId", c.getCustomerId(), "startDate",
                c.getStartDate().toString(), "dueDate", c.getDueDate().toString(), "depositAmount",
                c.getDepositAmount(), "lines", c.getItems().stream().map(i -> RentalAudit.snapshot("productId",
                        i.getProductId(), "qty", i.getQty(), "serials", RentalAudit.serials(i.getSerials()), "dailyRate",
                        i.getDailyRate())).toList());
    }

    /** Các trường sửa được (hạn trả, tiền cọc, ghi chú). */
    private static Map<String, Object> editable(RentalContract c) {
        return RentalAudit.snapshot("dueDate", c.getDueDate().toString(), "depositAmount", c.getDepositAmount(),
                "note", c.getNote());
    }

    // ------------------------------------------------------------------ catalog

    Map<Integer, JsonNode> loadProducts(List<RentalRequest.RentalLine> lines) {
        List<Integer> ids = lines.stream().map(RentalRequest.RentalLine::productId).distinct().toList();
        JsonNode data = downstream(() -> catalog.products(new CatalogClient.ProductIds(ids))).path("data");
        Map<Integer, JsonNode> result = new LinkedHashMap<>();
        for (JsonNode p : data.path("products")) {
            if (!p.path("deleted").asBoolean()) {
                result.put(p.path("id").asInt(), p);
            }
        }
        for (Integer id : ids) {
            if (!result.containsKey(id)) {
                throw invalid("items", "Sản phẩm " + id + " không tồn tại");
            }
        }
        return result;
    }

    private Map<String, Object> loadCustomer(Integer customerId) {
        JsonNode found = downstream(() -> catalog.partners(new CatalogClient.PartnerIds(null, List.of(customerId))))
                .path("data").path("customers");
        for (JsonNode c : found) {
            if (c.path("id").asInt() == customerId && !c.path("deleted").asBoolean()) {
                Map<String, Object> m = new LinkedHashMap<>();
                for (String f : List.of("code", "name", "customerType", "taxCode", "address", "phone", "email")) {
                    if (c.hasNonNull(f)) {
                        m.put(f, c.path(f).asText());
                    }
                }
                return m;
            }
        }
        throw invalid("customerId", "Khách hàng " + customerId + " không tồn tại");
    }

    private static Map<String, Object> snapshot(JsonNode p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", p.path("code").asText());
        m.put("name", p.path("name").asText());
        m.put("unit", p.path("unit").asText());
        m.put("hasSerial", p.path("hasSerial").asBoolean());
        return m;
    }

    // ------------------------------------------------------------------ event

    private Map<String, Object> createdPayload(RentalContract c) {
        Map<String, Object> p = basePayload(c);
        p.put("lines", c.getItems().stream().map(i -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("productId", i.getProductId());
            m.put("qty", i.getQty());
            m.put("dailyRate", i.getDailyRate());
            m.put("unitCost", i.getUnitCost());
            m.put("serials", i.getSerials());
            return m;
        }).toList());
        return p;
    }

    /**
     * Payload theo Docs/api/report-events.md (report-service ghi doanh thu RENT): penaltyAmount = phạt của lượt trả
     * này (phạt cộng dồn của phiếu ở contractPenaltyAmount); rentAmount = tiền thuê của SL trả lượt này, chốt lúc trả
     * (rental_return_items.rent_amount); hủy phiếu thì 0 – không có doanh thu.
     */
    static Map<String, Object> returnedPayload(RentalContract c, RentalReturn r) {
        Map<String, Object> p = basePayload(c);
        p.put("contractPenaltyAmount", c.getPenaltyAmount());
        p.put("penaltyAmount", r.getPenaltyAmount());
        p.put("salesUserId", c.getCreatedBy());
        p.put("returnId", r.getId());
        p.put("returnCode", r.getCode());
        p.put("returnWarehouseId", r.getReturnWarehouseId());
        p.put("returnDate", r.getReturnDate().toString());
        p.put("overdueDays", r.getOverdueDays());
        p.put("returnDepositDeducted", r.getDepositDeducted());
        Map<Long, RentalItem> itemById = c.getItems().stream()
                .collect(Collectors.toMap(RentalItem::getId, i -> i));
        p.put("lines", r.getItems().stream().map(ri -> {
            RentalItem i = itemById.get(ri.getRentalItemId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("rentalItemId", ri.getRentalItemId());
            m.put("productId", i.getProductId());
            m.put("qty", ri.getQty());
            m.put("rentAmount", ri.getRentAmount());
            m.put("serials", ri.getSerials());
            m.put("condition", ri.getItemCondition().name());
            return m;
        }).toList());
        return p;
    }

    private static Map<String, Object> basePayload(RentalContract c) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("rentalId", c.getId());
        p.put("code", c.getCode());
        p.put("rentalType", c.getRentalType().name());
        p.put("status", c.getStatus().name());
        p.put("warehouseId", c.getWarehouseId());
        p.put("customerId", c.getCustomerId());
        p.put("startDate", c.getStartDate().toString());
        p.put("dueDate", c.getDueDate().toString());
        p.put("depositAmount", c.getDepositAmount());
        p.put("depositDeducted", c.getDepositDeducted());
        p.put("totalRent", c.getTotalRent());
        p.put("penaltyAmount", c.getPenaltyAmount());
        return p;
    }

    // ------------------------------------------------------------------ tiện ích

    /**
     * total_rent = Σ tiền thuê đã chốt ở các lượt trả (hủy phiếu → 0). Phần chưa trả tính lúc đọc
     * ({@link RentalContract#accruedRent}), vì nó tăng theo ngày.
     */
    static void recalcRent(RentalContract c) {
        c.setTotalRent(c.getReturns().stream().flatMap(r -> r.getItems().stream())
                .map(RentalReturnItem::getRentAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    /**
     * Tiền thuê nếu thuê đủ tới hạn trả (mức cao nhất một phiếu có thể chốt, chưa kể phạt) không được vượt cột
     * DECIMAL(18,2) – chặn từ lúc lập / gia hạn (400) thay vì lỗi lúc trả hàng.
     */
    static void checkContractRent(RentalContract c) {
        long days = ChronoUnit.DAYS.between(c.getStartDate(), c.getDueDate());
        BigDecimal max = c.getItems().stream()
                .map(i -> i.getDailyRate().multiply(BigDecimal.valueOf((long) i.remaining() * days)))
                .reduce(c.getTotalRent(), BigDecimal::add);
        checkAmount("dueDate", "Tổng tiền thuê", max);
    }

    /** Lớn nhất của cột tiền DECIMAL(18,2). */
    static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999999999.99");

    /** Số tiền vượt cột DECIMAL(18,2) thì MySQL báo lỗi lúc lưu (trả nhầm 409 "dữ liệu bị trùng") → chặn trước, 400. */
    static void checkAmount(String field, String label, BigDecimal amount) {
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            throw invalid(field, label + " vượt giới hạn " + MAX_AMOUNT.toPlainString());
        }
    }

    private RentalContract lock(Integer id) {
        return contracts.lock(id).orElseThrow(RentalService::notFound);
    }

    private static void requireOpen(RentalContract c, String action) {
        if (!c.isOpen()) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "Phiếu đang ở trạng thái " + c.getStatus() + ", không " + action + " được");
        }
    }

    /** PCT-/PCM-/PTH-yyyy-nnnn; INSERT … ON DUPLICATE KEY UPDATE khóa dòng sequence tới hết transaction. */
    String nextCode(String prefix, int year) {
        contracts.nextSequence(prefix, year);
        return "%s-%d-%04d".formatted(prefix, year, contracts.currentSequence(prefix, year));
    }

    /**
     * Khóa cố định của phiếu khi gọi inventory. Kèm thời điểm tạo phiếu: DB rental tạo lại / khôi phục thì id phiếu lặp
     * lại, khóa chỉ theo id sẽ trùng khóa cũ còn trong Redis → inventory trả kết quả cũ, không trừ tồn.
     */
    static String contractKey(RentalContract c) {
        return REF_TYPE + ":" + c.getId() + epoch(c);
    }

    private static String epoch(RentalContract c) {
        return c.getCreatedAt() == null ? "" : ":" + c.getCreatedAt().toEpochSecond(java.time.ZoneOffset.UTC);
    }

    /** Mã tạm (≤ 30 ký tự, duy nhất) để lưu phiếu lấy id trước khi gọi inventory; thay bằng số thật sau đó. */
    private static String tempCode() {
        return "TMP" + UUID.randomUUID().toString().replace("-", "").substring(0, 27);
    }

    /**
     * Gọi inventory (có Idempotency-Key). Hết thời gian chờ / mất kết nối thì không biết inventory đã làm hay chưa →
     * gọi lại cùng khóa tới khi lần trước chạy xong (inventory trả DUPLICATE_REQUEST khi còn đang chạy, xong thì trả kết
     * quả cũ) để biết kết quả thật; vẫn không biết thì 503.
     */
    JsonNode inventoryCall(Supplier<JsonNode> call) {
        try {
            return downstream(call);
        } catch (BusinessException ex) {
            if (ex.getCode() != ErrorCode.SERVICE_UNAVAILABLE) {
                throw ex;
            }
        }
        for (int i = 0; i < IN_FLIGHT_POLLS; i++) {
            try {
                return call.get();
            } catch (BusinessException ex) {
                if (ex.getCode() != ErrorCode.DUPLICATE_REQUEST) {
                    throw ex;
                }
            } catch (RuntimeException ex) {
                break;
            }
            try {
                Thread.sleep(IN_FLIGHT_POLL_MS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "Không gọi được dịch vụ liên quan, thử lại sau");
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    /** Lỗi gọi sang service khác: lỗi nghiệp vụ giữ nguyên mã; mất kết nối / quá tải → 503. */
    static <T> T downstream(Supplier<T> call) {
        try {
            return call.get();
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "Không gọi được dịch vụ liên quan, thử lại sau");
        }
    }

    /** Xem phiếu: có quyền ở kho xuất hoặc ở kho đã nhận trả. */
    private static void checkRead(RentalContract c) {
        UserContext user = UserContextHolder.get();
        boolean ok = user.canAccessWarehouse(c.getWarehouseId().longValue()) || c.getReturns().stream()
                .anyMatch(r -> user.canAccessWarehouse(r.getReturnWarehouseId().longValue()));
        if (!ok) {
            throw new BusinessException(ErrorCode.WAREHOUSE_FORBIDDEN);
        }
    }

    private static void checkAccess(Integer warehouseId) {
        if (!UserContextHolder.get().canAccessWarehouse(warehouseId.longValue())) {
            throw new BusinessException(ErrorCode.WAREHOUSE_FORBIDDEN);
        }
    }

    private static Integer currentUserId() {
        Long id = UserContextHolder.get().userId();
        return id == null ? 0 : id.intValue();
    }

    private static String trimToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    private static BusinessException notFound() {
        return new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy phiếu thuê / mượn");
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                Map.of(field, message));
    }
}
