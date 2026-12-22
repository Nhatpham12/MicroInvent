package com.microinvent.inventory.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.event.EventTypes;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.PageResponse;
import com.microinvent.inventory.client.CatalogClient;
import com.microinvent.inventory.domain.StockBalance;
import com.microinvent.inventory.domain.StockHold;
import com.microinvent.inventory.domain.StockItem;
import com.microinvent.inventory.domain.StockMovement;
import com.microinvent.inventory.domain.StockTransfer;
import com.microinvent.inventory.domain.StockTransferItem;
import com.microinvent.inventory.domain.TransferDiscrepancy;
import com.microinvent.inventory.domain.Warehouse;
import com.microinvent.inventory.repository.StockBalanceRepository;
import com.microinvent.inventory.repository.StockHoldRepository;
import com.microinvent.inventory.repository.StockItemRepository;
import com.microinvent.inventory.repository.StockMovementRepository;
import com.microinvent.inventory.repository.StockTransferRepository;
import com.microinvent.inventory.repository.WarehouseRepository;
import com.microinvent.inventory.web.dto.StockReleaseRequest;
import com.microinvent.inventory.web.dto.StockReserveRequest;
import com.microinvent.inventory.web.dto.TransferReceiveRequest;
import com.microinvent.inventory.web.dto.TransferRejectRequest;
import com.microinvent.inventory.web.dto.TransferRequest;
import com.microinvent.inventory.web.dto.TransferResolveRequest;
import com.microinvent.inventory.web.dto.TransferShipRequest;
import com.microinvent.inventory.web.dto.TransferView;
import com.microinvent.tenant.outbox.OutboxWriter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

/**
 * Chuyển kho 8 trạng thái (SRS 3.10.5, UC-004/005, kịch bản 8.5#3, #4, #9). Cùng service với tồn kho nên thay đổi tồn
 * nằm chung transaction với đổi trạng thái phiếu.
 * <ul>
 * <li>Gửi duyệt: giữ hàng kho nguồn (hold TRANSFER); giá trị dưới ngưỡng → duyệt luôn.</li>
 * <li>Từ chối / hủy (trước khi xuất): nhả hàng giữ.</li>
 * <li>Xuất: trừ tồn thực + giữ của kho nguồn, cộng qty_in_transit_in kho đích, serial → IN_TRANSIT.</li>
 * <li>Nhận: cộng tồn kho đích theo số nhận (hỏng vào qty_damaged); thiếu vẫn nằm trong qty_in_transit_in cho tới khi
 * xử lý sai lệch; thừa chỉ ghi biên bản.</li>
 * </ul>
 * Thứ tự khóa: phiếu → dòng tồn (productId, warehouseId tăng dần) → lượt giữ / serial – giống InternalStockService để
 * phiếu chuyển A→B và B→A cùng sản phẩm không khóa chéo nhau.
 */
@Service
@Transactional
public class TransferService {

    static final String PREFIX = "PCK";
    static final String AGGREGATE = "TRANSFER";
    private static final String EVENT_SUBMITTED = EventTypes.TRANSFER_SUBMITTED;
    private static final String EVENT_SHIPPED = EventTypes.TRANSFER_SHIPPED;
    private static final String EVENT_RECEIVED = EventTypes.TRANSFER_RECEIVED;
    private static final String EVENT_DISCREPANCY = EventTypes.TRANSFER_DISCREPANCY;

    private final StockTransferRepository transfers;
    private final WarehouseRepository warehouses;
    private final StockBalanceRepository balances;
    private final StockItemRepository items;
    private final StockHoldRepository holds;
    private final StockMovementRepository movements;
    private final InternalStockService stock;
    private final CatalogClient catalog;
    private final OutboxWriter outbox;
    private final Clock clock;
    private final BigDecimal approvalThreshold;
    private final TransferOverdueSettings overdueSettings;
    private final TransactionTemplate readOnlyTx;
    private final InventoryAudit audit;

    public TransferService(StockTransferRepository transfers, WarehouseRepository warehouses,
            StockBalanceRepository balances, StockItemRepository items, StockHoldRepository holds,
            StockMovementRepository movements, InternalStockService stock, CatalogClient catalog, OutboxWriter outbox,
            Clock clock, @Value("${microinvent.transfer.approval-threshold:0}") BigDecimal approvalThreshold,
            TransferOverdueSettings overdueSettings, PlatformTransactionManager txManager, InventoryAudit audit) {
        this.audit = audit;
        this.transfers = transfers;
        this.warehouses = warehouses;
        this.balances = balances;
        this.items = items;
        this.holds = holds;
        this.movements = movements;
        this.stock = stock;
        this.catalog = catalog;
        this.outbox = outbox;
        this.clock = clock;
        this.approvalThreshold = approvalThreshold;
        this.overdueSettings = overdueSettings;
        this.readOnlyTx = new TransactionTemplate(txManager);
        this.readOnlyTx.setReadOnly(true);
    }

    // ------------------------------------------------------------------ tra cứu

    /**
     * Không mở transaction ở ngoài: đọc TRANSFER_OVERDUE_DAYS (có thể gọi identity) trước, rồi mới truy vấn trong
     * transaction chỉ đọc – identity chậm không giữ connection DB. {@link #get} cũng vậy.
     *
     * @param direction "out" / "in" so với kho đang làm việc (X-Warehouse-Id); null = cả hai chiều
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PageResponse<TransferView> list(String direction, StockTransfer.Status status, Integer warehouseId,
            Boolean overdue, LocalDate from, LocalDate to, Pageable pageable) {
        UserContext user = UserContextHolder.get();
        Integer fromWh = null;
        Integer toWh = null;
        if (direction != null) {
            if (user.currentWarehouseId() == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "Lọc chuyển đi / chuyển đến cần chọn kho đang làm việc (X-Warehouse-Id)");
            }
            Integer current = user.currentWarehouseId().intValue();
            checkAccess(current);
            switch (direction) {
                case "out" -> fromWh = current;
                case "in" -> toWh = current;
                default -> throw new BusinessException(ErrorCode.BAD_REQUEST, "direction chỉ nhận out hoặc in");
            }
        }
        if (warehouseId != null) {
            checkAccess(warehouseId);
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "Ngày bắt đầu phải trước ngày kết thúc");
        }
        Set<Integer> mine = user.warehouseIds().stream().map(Long::intValue).collect(Collectors.toSet());
        Set<Integer> ids = mine.isEmpty() ? Set.of(-1) : mine; // tránh "IN ()" rỗng
        Integer fromFilter = fromWh;
        Integer toFilter = toWh;
        LocalDate today = LocalDate.now(clock);
        LocalDateTime shippedBefore = shippedBefore();
        return readOnlyTx.execute(tx -> {
            Map<Integer, String> names = warehouseNames();
            var page = transfers.search(user.allWarehouses(), ids, fromFilter, toFilter, warehouseId, status, overdue,
                    today, shippedBefore, from == null ? null : from.atStartOfDay(),
                    to == null ? null : to.plusDays(1).atStartOfDay(), pageable);
            return PageResponse.of(page.map(t -> TransferView.of(t, names, isOverdue(t, today, shippedBefore),
                    false)));
        });
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public TransferView get(Integer id) {
        LocalDate today = LocalDate.now(clock);
        LocalDateTime shippedBefore = shippedBefore();
        return readOnlyTx.execute(tx -> {
            StockTransfer t = transfers.findById(id).orElseThrow(TransferService::notFound);
            checkRead(t);
            return TransferView.of(t, warehouseNames(), isOverdue(t, today, shippedBefore), true);
        });
    }

    /** Dùng cho in biên bản (TransferPdfService). */
    @Transactional(readOnly = true)
    public StockTransfer load(Integer id) {
        StockTransfer t = transfers.findById(id).orElseThrow(TransferService::notFound);
        checkRead(t);
        t.getItems().size();
        t.getDiscrepancies().forEach(d -> d.getItem().getId());
        return t;
    }

    // ------------------------------------------------------------------ nháp

    public TransferView create(TransferRequest req) {
        StockTransfer t = new StockTransfer();
        t.setCode(nextCode(LocalDate.now(clock).getYear()));
        t.setCreatedBy(currentUserId());
        apply(t, req);
        transfers.save(t);
        audit("CREATE", t, t.getFromWarehouseId(), null, lines(t));
        return view(t);
    }

    /** Chỉ sửa khi DRAFT (phiếu bị từ chối cũng quay về DRAFT). */
    public TransferView update(Integer id, TransferRequest req) {
        StockTransfer t = lock(id);
        checkAccess(t.getFromWarehouseId());
        requireStatus(t, "sửa", StockTransfer.Status.DRAFT);
        Map<String, Object> before = lines(t);
        apply(t, req);
        audit("UPDATE", t, t.getFromWarehouseId(), before, lines(t));
        return view(t);
    }

    /** Kho nguồn ≠ kho đích, cả 2 đang hoạt động; snapshot sản phẩm từ catalog; kiểm quy tắc serial. */
    void apply(StockTransfer t, TransferRequest req) {
        if (req.fromWarehouseId().equals(req.toWarehouseId())) {
            throw invalid("toWarehouseId", "Kho đích phải khác kho nguồn");
        }
        checkDate(req.expectedDate());
        checkAccess(req.fromWarehouseId());
        requireActive(req.fromWarehouseId());
        requireActive(req.toWarehouseId());
        Map<Integer, JsonNode> products = loadProducts(req.items());
        checkSerials(req.items(), products);

        t.setFromWarehouseId(req.fromWarehouseId());
        t.setToWarehouseId(req.toWarehouseId());
        t.setExpectedDate(req.expectedDate());
        t.setReason(trimToNull(req.reason()));
        t.setNote(trimToNull(req.note()));
        t.getItems().clear();
        for (TransferRequest.Line l : req.items()) {
            StockTransferItem i = new StockTransferItem();
            i.setTransfer(t);
            i.setProductId(l.productId());
            i.setProductSnapshot(snapshot(products.get(l.productId())));
            i.setQtySent(l.qtySent());
            i.setSerialsSent(l.serialsSent() == null || l.serialsSent().isEmpty() ? null
                    : l.serialsSent().stream().map(String::trim).toList());
            t.getItems().add(i);
        }
    }

    // ------------------------------------------------------------------ gửi duyệt / duyệt / từ chối / hủy

    /**
     * DRAFT → PENDING: giữ hàng kho nguồn (thiếu → 409 STOCK_NOT_ENOUGH, không giữ dòng nào). Giá trị theo giá vốn dưới
     * {@code approval-threshold} (> 0) thì APPROVED luôn. READ COMMITTED để reserve đọc được hold vừa commit (xem
     * InternalStockService#reserve).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TransferView submit(Integer id) {
        StockTransfer t = lock(id);
        checkAccess(t.getFromWarehouseId());
        requireStatus(t, "gửi duyệt", StockTransfer.Status.DRAFT);
        requireActive(t.getToWarehouseId());
        List<StockReserveRequest.Line> lines = t.getItems().stream()
                .map(i -> new StockReserveRequest.Line(i.getProductId(), i.getQtySent(), i.getSerialsSent()))
                .toList();
        stock.reserveForTransfer(new StockReserveRequest(t.getFromWarehouseId(), StockHold.RefType.TRANSFER,
                t.getId(), currentUserId(), null, null, lines));

        t.setTotalValue(estimateValue(t));
        boolean autoApproved = approvalThreshold.signum() > 0 && t.getTotalValue().compareTo(approvalThreshold) < 0;
        t.setStatus(autoApproved ? StockTransfer.Status.APPROVED : StockTransfer.Status.PENDING);
        t.setApprovedBy(null);
        Map<String, Object> payload = payload(t);
        payload.put("autoApproved", autoApproved);
        outbox.append(EVENT_SUBMITTED, AGGREGATE, t.getId(), payload);
        audit("SUBMIT", t, t.getFromWarehouseId(), status(StockTransfer.Status.DRAFT),
                InventoryAudit.snapshot("totalValue", t.getTotalValue(), "autoApproved", autoApproved));
        return view(t);
    }

    public TransferView approve(Integer id) {
        StockTransfer t = lock(id);
        checkAccess(t.getFromWarehouseId());
        requireStatus(t, "duyệt", StockTransfer.Status.PENDING);
        t.setStatus(StockTransfer.Status.APPROVED);
        t.setApprovedBy(currentUserId());
        audit("APPROVE", t, t.getFromWarehouseId(), status(StockTransfer.Status.PENDING), Map.of());
        return view(t);
    }

    /** PENDING → DRAFT, nhả hàng giữ; người lập sửa rồi gửi duyệt lại. */
    public TransferView reject(Integer id, TransferRejectRequest req) {
        StockTransfer t = lock(id);
        checkAccess(t.getFromWarehouseId());
        requireStatus(t, "từ chối", StockTransfer.Status.PENDING);
        stock.release(new StockReleaseRequest(StockHold.RefType.TRANSFER, t.getId()));
        t.setStatus(StockTransfer.Status.DRAFT);
        t.setRejectReason(req.reason().trim());
        t.setApprovedBy(null);
        audit("REJECT", t, t.getFromWarehouseId(), status(StockTransfer.Status.PENDING),
                InventoryAudit.snapshot("reason", t.getRejectReason()));
        return view(t);
    }

    /** Chỉ hủy được trước khi xuất (8.5#9); nhả hàng giữ nếu đã gửi duyệt. */
    public TransferView cancel(Integer id) {
        StockTransfer t = lock(id);
        checkAccess(t.getFromWarehouseId());
        requireStatus(t, "hủy (chỉ hủy được phiếu chưa xuất)", StockTransfer.Status.DRAFT,
                StockTransfer.Status.PENDING, StockTransfer.Status.APPROVED);
        StockTransfer.Status old = t.getStatus();
        if (old != StockTransfer.Status.DRAFT) {
            stock.release(new StockReleaseRequest(StockHold.RefType.TRANSFER, t.getId()));
        }
        t.setStatus(StockTransfer.Status.CANCELLED);
        audit("CANCEL", t, t.getFromWarehouseId(), status(old), Map.of());
        return view(t);
    }

    // ------------------------------------------------------------------ xuất

    /**
     * APPROVED → IN_TRANSIT (8.5#3): trừ tồn thực + giữ kho nguồn theo hold của phiếu, cộng qty_in_transit_in kho đích,
     * serial rời kho (IN_TRANSIT). Ghi giá vốn từng dòng để kho đích tính lại giá vốn bình quân khi nhận.
     */
    public TransferView ship(Integer id, TransferShipRequest req) {
        StockTransfer t = lock(id);
        checkAccess(t.getFromWarehouseId());
        requireStatus(t, "xuất", StockTransfer.Status.APPROVED);
        if (req != null) {
            checkDate(req.expectedDate());
        }
        Integer from = t.getFromWarehouseId();
        Integer to = t.getToWarehouseId();
        requireWritable(from);
        requireActive(to);

        Map<Integer, Integer> qtyByProduct = new TreeMap<>();
        t.getItems().forEach(i -> qtyByProduct.merge(i.getProductId(), i.getQtySent(), Integer::sum));
        Map<Integer, StockBalance> src = new HashMap<>();
        Map<Integer, StockBalance> dst = new HashMap<>();
        for (Integer productId : qtyByProduct.keySet()) {
            lockPair(productId, from, to, src, dst);
        }
        List<StockHold> active = holds.lockActiveByRef(StockHold.RefType.TRANSFER, t.getId());
        Map<Integer, Integer> heldByProduct = new TreeMap<>();
        active.forEach(h -> heldByProduct.merge(h.getProductId(), h.getQty(), Integer::sum));
        if (!heldByProduct.equals(qtyByProduct)) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "Hàng giữ của phiếu không khớp số lượng chuyển, hãy hủy phiếu và lập lại");
        }
        Map<String, StockItem> units = lockSerials(t.getItems().stream().filter(StockTransferItem::hasSerials)
                .flatMap(i -> i.getSerialsSent().stream()).toList());
        List<String> notHeld = units.values().stream().filter(u -> u.getStatus() != StockItem.Status.HOLD
                || !StockHold.RefType.TRANSFER.name().equals(u.getCurrentRefType())
                || !t.getId().equals(u.getCurrentRefId())).map(StockItem::getSerial).toList();
        if (!notHeld.isEmpty()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Serial không còn được giữ cho phiếu này",
                    Map.of("serials", notHeld));
        }

        LocalDateTime now = LocalDateTime.now(clock);
        BigDecimal total = BigDecimal.ZERO;
        for (StockTransferItem i : t.getItems()) {
            StockBalance s = src.get(i.getProductId());
            i.setUnitCost(i.hasSerials() ? averageCost(i.getSerialsSent().stream().map(units::get).toList())
                    : s.getAvgCost());
            total = total.add(i.getUnitCost().multiply(BigDecimal.valueOf(i.getQtySent())));
            if (i.hasSerials()) {
                for (String serial : i.getSerialsSent()) {
                    StockItem u = units.get(serial);
                    u.setStatus(StockItem.Status.IN_TRANSIT);
                    u.setWarehouseId(null);
                    u.setLastWarehouseId(from);
                    u.setCurrentRefType(StockHold.RefType.TRANSFER.name());
                    u.setCurrentRefId(t.getId());
                }
            }
        }
        for (Map.Entry<Integer, Integer> e : qtyByProduct.entrySet()) {
            StockBalance s = src.get(e.getKey());
            int qty = e.getValue();
            BigDecimal unitCost = lineCost(t.getItems(), e.getKey());
            int before = s.getQtyOnHand();
            s.setQtyOnHand(before - qty);
            s.setQtyHold(s.getQtyHold() - qty);
            StockBalance d = dst.get(e.getKey());
            d.setQtyInTransitIn(d.getQtyInTransitIn() + qty);
            movements.save(movement(e.getKey(), from, StockMovement.Type.TRANSFER_OUT, t.getId(), -qty, before,
                    unitCost));
        }
        active.forEach(h -> h.setStatus(StockHold.Status.CONSUMED));

        t.setStatus(StockTransfer.Status.IN_TRANSIT);
        t.setShippedBy(currentUserId());
        t.setShippedAt(now);
        t.setTotalValue(total);
        if (req != null) {
            t.setShippingMethod(req.shippingMethod());
            t.setTrackingNo(trimToNull(req.trackingNo()));
            if (req.shippingCost() != null) {
                t.setShippingCost(req.shippingCost());
            }
            if (req.expectedDate() != null) {
                t.setExpectedDate(req.expectedDate());
            }
        }
        outbox.append(EVENT_SHIPPED, AGGREGATE, t.getId(), payload(t));
        audit("SHIP", t, t.getFromWarehouseId(), status(StockTransfer.Status.APPROVED), Map.of());
        return view(t);
    }

    // ------------------------------------------------------------------ nhận

    /**
     * IN_TRANSIT → RECEIVED, hoặc DISCREPANCY nếu thiếu / hỏng / thừa (UC-005, 8.5#4). Phải khai đủ mọi dòng. Hàng có
     * serial: serial nhận phải thuộc phiếu (khớp serial), số serial = số nhận; serial không nhận vẫn IN_TRANSIT.
     */
    public TransferView receive(Integer id, TransferReceiveRequest req) {
        StockTransfer t = lock(id);
        checkAccess(t.getToWarehouseId());
        requireStatus(t, "nhận", StockTransfer.Status.IN_TRANSIT);
        Integer to = t.getToWarehouseId();
        requireWritable(to);

        Map<Long, TransferReceiveRequest.Item> byId = new LinkedHashMap<>();
        for (TransferReceiveRequest.Item r : req.items()) {
            if (byId.put(r.itemId(), r) != null) {
                throw invalid("items", "Dòng " + r.itemId() + " bị khai 2 lần");
            }
        }
        Set<Long> itemIds = t.getItems().stream().map(StockTransferItem::getId).collect(Collectors.toSet());
        for (Long itemId : byId.keySet()) {
            if (!itemIds.contains(itemId)) {
                throw invalid("items", "Dòng " + itemId + " không thuộc phiếu");
            }
        }
        if (byId.size() != itemIds.size()) {
            throw invalid("items", "Phải khai số nhận cho tất cả " + itemIds.size() + " dòng của phiếu");
        }
        List<String> receivedSerials = new ArrayList<>();
        for (StockTransferItem i : t.getItems()) {
            receivedSerials.addAll(validateReceive(i, byId.get(i.getId())));
        }

        Map<Integer, StockBalance> dst = new HashMap<>();
        t.getItems().stream().map(StockTransferItem::getProductId).distinct().sorted()
                .forEach(p -> dst.put(p, balances.lock(p, to).orElseThrow()));
        Map<String, StockItem> units = lockInTransit(t, receivedSerials);

        for (StockTransferItem i : t.getItems()) {
            TransferReceiveRequest.Item r = byId.get(i.getId());
            int received = r.qtyReceived();
            int booked = Math.min(received, i.getQtySent());
            int damaged = damagedOf(i, r);
            StockBalance d = dst.get(i.getProductId());
            if (booked > 0) {
                d.setQtyInTransitIn(d.getQtyInTransitIn() - booked);
                int before = d.getQtyOnHand();
                d.setAvgCost(InternalStockService.weightedAverage(d.getAvgCost(), before, i.getUnitCost(), booked));
                d.setQtyOnHand(before + booked);
                d.setQtyDamaged(d.getQtyDamaged() + damaged);
                movements.save(movement(i.getProductId(), to, StockMovement.Type.TRANSFER_IN, t.getId(), booked,
                        before, i.getUnitCost()));
            }
            List<String> serials = trimmed(r.serialsReceived());
            List<String> damagedSerials = trimmed(r.serialsDamaged());
            for (String serial : serials) {
                StockItem u = units.get(serial);
                u.setStatus(damagedSerials.contains(serial) ? StockItem.Status.DAMAGED : StockItem.Status.AVAILABLE);
                u.setWarehouseId(to);
                u.setLastWarehouseId(to);
                u.setCurrentRefType(null);
                u.setCurrentRefId(null);
            }
            i.setQtyReceived(received);
            i.setQtyDamaged(damaged);
            i.setSerialsReceived(i.hasSerials() ? serials : null);
            i.setSerialsDamaged(damagedSerials.isEmpty() ? null : damagedSerials);
            i.setConditionNote(trimToNull(r.conditionNote()));

            if (booked < i.getQtySent()) {
                t.getDiscrepancies().add(discrepancy(t, i, TransferDiscrepancy.Type.MISSING, booked - i.getQtySent()));
            }
            if (damaged > 0) {
                t.getDiscrepancies().add(discrepancy(t, i, TransferDiscrepancy.Type.DAMAGED, -damaged));
            }
            if (received > i.getQtySent()) {
                t.getDiscrepancies().add(discrepancy(t, i, TransferDiscrepancy.Type.EXCESS, received - i.getQtySent()));
            }
        }
        boolean hasDiscrepancy = !t.getDiscrepancies().isEmpty();
        t.setStatus(hasDiscrepancy ? StockTransfer.Status.DISCREPANCY : StockTransfer.Status.RECEIVED);
        t.setReceivedBy(currentUserId());
        t.setReceivedAt(LocalDateTime.now(clock));
        transfers.saveAndFlush(t); // có id sai lệch để đưa vào event
        outbox.append(EVENT_RECEIVED, AGGREGATE, t.getId(), payload(t));
        if (hasDiscrepancy) {
            outbox.append(EVENT_DISCREPANCY, AGGREGATE, t.getId(), payload(t));
        }
        audit("RECEIVE", t, t.getToWarehouseId(), status(StockTransfer.Status.IN_TRANSIT), InventoryAudit.snapshot(
                "lines", t.getItems().stream().map(i -> InventoryAudit.snapshot("productId", i.getProductId(),
                        "qtySent", i.getQtySent(), "qtyReceived", i.getQtyReceived(), "serialsReceived",
                        InventoryAudit.serials(i.getSerialsReceived()), "qtyDamaged", i.getQtyDamaged(),
                        "serialsDamaged", InventoryAudit.serials(i.getSerialsDamaged()))).toList()));
        return view(t);
    }

    /** Kiểm 1 dòng nhận; trả các serial nhận (đã trim). */
    private static List<String> validateReceive(StockTransferItem i, TransferReceiveRequest.Item r) {
        String label = "Sản phẩm " + i.getProductSnapshot().getOrDefault("code", i.getProductId());
        List<String> serials = trimmed(r.serialsReceived());
        List<String> damagedSerials = trimmed(r.serialsDamaged());
        int damaged = r.qtyDamaged() != null ? r.qtyDamaged() : damagedSerials.size();
        if (!i.hasSerials()) {
            if (!serials.isEmpty() || !damagedSerials.isEmpty()) {
                throw invalid("serialsReceived", label + " không quản lý serial");
            }
            if (damaged > Math.min(r.qtyReceived(), i.getQtySent())) {
                throw invalid("qtyDamaged", label + ": số hỏng vượt số nhận");
            }
            return List.of();
        }
        if (new HashSet<>(serials).size() != serials.size()) {
            throw invalid("serialsReceived", label + ": serial nhận bị lặp");
        }
        if (serials.size() != r.qtyReceived()) {
            throw invalid("serialsReceived", label + ": cần đúng " + r.qtyReceived() + " serial nhận");
        }
        List<String> foreign = serials.stream().filter(s -> !i.getSerialsSent().contains(s)).toList();
        if (!foreign.isEmpty()) {
            throw invalid("serialsReceived", label + ": serial không thuộc phiếu chuyển " + foreign);
        }
        if (!serials.containsAll(damagedSerials) || new HashSet<>(damagedSerials).size() != damagedSerials.size()) {
            throw invalid("serialsDamaged", label + ": serial hỏng phải nằm trong serial nhận, không lặp");
        }
        if (damaged != damagedSerials.size()) {
            throw invalid("qtyDamaged", label + ": số hỏng phải bằng số serial hỏng");
        }
        return serials;
    }

    private static int damagedOf(StockTransferItem i, TransferReceiveRequest.Item r) {
        return r.qtyDamaged() != null ? r.qtyDamaged() : trimmed(r.serialsDamaged()).size();
    }

    // ------------------------------------------------------------------ sai lệch / đóng phiếu

    /** Xử lý 1 sai lệch đang PENDING của phiếu DISCREPANCY – các cách hợp lệ xem TransferResolveRequest. */
    public TransferView resolve(Integer id, Integer discrepancyId, TransferResolveRequest req) {
        StockTransfer t = lock(id);
        checkAccess(t.getToWarehouseId());
        TransferDiscrepancy d = t.getDiscrepancies().stream().filter(x -> x.getId().equals(discrepancyId))
                .findFirst().orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy sai lệch"));
        requireStatus(t, "xử lý sai lệch", StockTransfer.Status.DISCREPANCY);
        if (d.getResolution() != TransferDiscrepancy.Resolution.PENDING) {
            throw new BusinessException(ErrorCode.CONFLICT, "Sai lệch đã được xử lý");
        }
        TransferDiscrepancy.Resolution res = req.resolution();
        boolean allowed = switch (d.getDiffType()) {
            case MISSING -> res != TransferDiscrepancy.Resolution.PENDING;
            case DAMAGED -> res == TransferDiscrepancy.Resolution.LOSS
                    || res == TransferDiscrepancy.Resolution.RETURN_TO_SOURCE;
            case EXCESS -> res == TransferDiscrepancy.Resolution.RETURN_TO_SOURCE;
        };
        if (!allowed) {
            throw invalid("resolution", switch (d.getDiffType()) {
                case MISSING -> "Hàng thiếu: chọn RESEND, LOSS hoặc RETURN_TO_SOURCE";
                case DAMAGED -> "Hàng hỏng: chọn LOSS hoặc RETURN_TO_SOURCE (gửi bổ sung thì lập phiếu chuyển mới)";
                case EXCESS -> "Hàng thừa: chỉ RETURN_TO_SOURCE (trả lại kho nguồn)";
            });
        }
        boolean touchesSource = res == TransferDiscrepancy.Resolution.RETURN_TO_SOURCE
                && d.getDiffType() != TransferDiscrepancy.Type.EXCESS;
        if (touchesSource) {
            checkAccess(t.getFromWarehouseId());
        }
        switch (d.getDiffType()) {
            case MISSING -> resolveMissing(t, d.getItem(), -d.getQtyDiff(), res);
            case DAMAGED -> {
                if (res == TransferDiscrepancy.Resolution.RETURN_TO_SOURCE) {
                    returnDamaged(t, d.getItem(), -d.getQtyDiff());
                }
            }
            case EXCESS -> {
                // hàng thừa chưa từng vào tồn: trả lại kho nguồn chỉ là việc vật lý, ghi biên bản
            }
        }
        d.setResolution(res);
        d.setResolvedBy(currentUserId());
        d.setResolvedAt(LocalDateTime.now(clock));
        d.setNote(trimToNull(req.note()));
        audit("RESOLVE_DISCREPANCY", t, t.getToWarehouseId(), null, InventoryAudit.snapshot("discrepancyId",
                d.getId(), "diffType", d.getDiffType(), "qtyDiff", d.getQtyDiff(), "resolution", res,
                "note", d.getNote()));
        return view(t);
    }

    /** Phần thiếu đang nằm trong qty_in_transit_in kho đích: giao bổ sung tới kho đích / mất / quay về kho nguồn. */
    private void resolveMissing(StockTransfer t, StockTransferItem i, int qty, TransferDiscrepancy.Resolution res) {
        Integer from = t.getFromWarehouseId();
        Integer to = t.getToWarehouseId();
        if (res == TransferDiscrepancy.Resolution.RESEND) {
            requireWritable(to);
        } else if (res == TransferDiscrepancy.Resolution.RETURN_TO_SOURCE) {
            requireWritable(from);
        }
        Map<Integer, StockBalance> src = new HashMap<>();
        Map<Integer, StockBalance> dst = new HashMap<>();
        lockPair(i.getProductId(), from, to, src, dst);
        List<String> missingSerials = !i.hasSerials() ? List.of() : i.getSerialsSent().stream()
                .filter(s -> i.getSerialsReceived() == null || !i.getSerialsReceived().contains(s)).toList();
        Map<String, StockItem> units = lockInTransit(t, missingSerials);

        StockBalance d = dst.get(i.getProductId());
        d.setQtyInTransitIn(d.getQtyInTransitIn() - qty);
        switch (res) {
            case RESEND -> {
                int before = d.getQtyOnHand();
                d.setAvgCost(InternalStockService.weightedAverage(d.getAvgCost(), before, i.getUnitCost(), qty));
                d.setQtyOnHand(before + qty);
                movements.save(movement(i.getProductId(), to, StockMovement.Type.TRANSFER_IN, t.getId(), qty, before,
                        i.getUnitCost()));
                units.values().forEach(u -> placeAt(u, to, StockItem.Status.AVAILABLE));
                i.setQtyReceived((i.getQtyReceived() == null ? 0 : i.getQtyReceived()) + qty);
                if (i.hasSerials()) {
                    List<String> received = new ArrayList<>(i.getSerialsReceived() == null ? List.of()
                            : i.getSerialsReceived());
                    received.addAll(missingSerials);
                    i.setSerialsReceived(received);
                }
            }
            case RETURN_TO_SOURCE -> {
                StockBalance s = src.get(i.getProductId());
                int before = s.getQtyOnHand();
                s.setAvgCost(InternalStockService.weightedAverage(s.getAvgCost(), before, i.getUnitCost(), qty));
                s.setQtyOnHand(before + qty);
                movements.save(movement(i.getProductId(), from, StockMovement.Type.TRANSFER_IN, t.getId(), qty, before,
                        i.getUnitCost()));
                units.values().forEach(u -> placeAt(u, from, StockItem.Status.AVAILABLE));
            }
            default -> {
                // LOSS: hàng không còn ở kho nào – chỉ giảm "đang chuyển đến", serial ghi nhận mất. Nhật ký ghi
                // DAMAGED ở kho đích để lịch sử / báo cáo thấy phần hàng mất: qty_change = -số mất, qty_before /
                // qty_after là qty_in_transit_in (tồn thực không đổi – giống markDamaged ghi theo qty_damaged).
                StockMovement m = movement(i.getProductId(), to, StockMovement.Type.DAMAGED, t.getId(), -qty,
                        d.getQtyInTransitIn() + qty, i.getUnitCost());
                m.setStockItemId(units.size() == 1 ? units.values().iterator().next().getId() : null);
                movements.save(m);
                units.values().forEach(u -> {
                    u.setStatus(StockItem.Status.LOST);
                    u.setWarehouseId(null);
                });
            }
        }
    }

    /** Gửi hàng hỏng đã nhận về kho nguồn: chuyển qty (cả tồn thực và qty_damaged) từ kho đích sang kho nguồn. */
    private void returnDamaged(StockTransfer t, StockTransferItem i, int qty) {
        Integer from = t.getFromWarehouseId();
        Integer to = t.getToWarehouseId();
        requireWritable(from);
        requireWritable(to);
        Map<Integer, StockBalance> src = new HashMap<>();
        Map<Integer, StockBalance> dst = new HashMap<>();
        lockPair(i.getProductId(), from, to, src, dst);
        List<String> serials = i.getSerialsDamaged() == null ? List.of() : i.getSerialsDamaged();
        Map<String, StockItem> units = lockSerials(serials);
        List<String> moved = serials.stream().filter(s -> {
            StockItem u = units.get(s);
            return u.getStatus() != StockItem.Status.DAMAGED || !to.equals(u.getWarehouseId());
        }).toList();
        StockBalance d = dst.get(i.getProductId());
        if (!moved.isEmpty() || d.getQtyDamaged() < qty) {
            throw new BusinessException(ErrorCode.CONFLICT, "Hàng hỏng không còn nguyên ở kho đích để gửi trả",
                    moved.isEmpty() ? null : Map.of("serials", moved));
        }
        int dBefore = d.getQtyOnHand();
        d.setAvgCost(InternalStockService.weightedAverageAfterRemoval(d.getAvgCost(), dBefore, i.getUnitCost(), qty));
        d.setQtyOnHand(dBefore - qty);
        d.setQtyDamaged(d.getQtyDamaged() - qty);
        movements.save(movement(i.getProductId(), to, StockMovement.Type.TRANSFER_OUT, t.getId(), -qty, dBefore,
                i.getUnitCost()));
        StockBalance s = src.get(i.getProductId());
        int sBefore = s.getQtyOnHand();
        s.setAvgCost(InternalStockService.weightedAverage(s.getAvgCost(), sBefore, i.getUnitCost(), qty));
        s.setQtyOnHand(sBefore + qty);
        s.setQtyDamaged(s.getQtyDamaged() + qty);
        movements.save(movement(i.getProductId(), from, StockMovement.Type.TRANSFER_IN, t.getId(), qty, sBefore,
                i.getUnitCost()));
        units.values().forEach(u -> placeAt(u, from, StockItem.Status.DAMAGED));
    }

    /** RECEIVED → COMPLETED; DISCREPANCY → COMPLETED khi mọi sai lệch đã xử lý. */
    public TransferView complete(Integer id) {
        StockTransfer t = lock(id);
        checkAccess(t.getToWarehouseId());
        requireStatus(t, "đóng", StockTransfer.Status.RECEIVED, StockTransfer.Status.DISCREPANCY);
        long pending = t.getDiscrepancies().stream()
                .filter(d -> d.getResolution() == TransferDiscrepancy.Resolution.PENDING).count();
        if (pending > 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "Còn " + pending + " sai lệch chưa xử lý");
        }
        StockTransfer.Status old = t.getStatus();
        t.setStatus(StockTransfer.Status.COMPLETED);
        audit("COMPLETE", t, t.getToWarehouseId(), status(old), Map.of());
        return view(t);
    }

    // ------------------------------------------------------------------ nhật ký thao tác

    /** after = mã + trạng thái hiện tại + {@code extra}; warehouseId = kho thực hiện thao tác. */
    private void audit(String action, StockTransfer t, Integer warehouseId, Map<String, Object> before,
            Map<String, Object> extra) {
        Map<String, Object> after = InventoryAudit.snapshot("code", t.getCode(), "status", t.getStatus());
        after.putAll(extra);
        audit.record(action, AGGREGATE, t.getId(), warehouseId, before, after);
    }

    private static Map<String, Object> status(StockTransfer.Status s) {
        return InventoryAudit.snapshot("status", s);
    }

    private static Map<String, Object> lines(StockTransfer t) {
        return InventoryAudit.snapshot("fromWarehouseId", t.getFromWarehouseId(), "toWarehouseId",
                t.getToWarehouseId(), "expectedDate", t.getExpectedDate() == null ? null : t.getExpectedDate().toString(),
                "items", t.getItems().stream().map(i -> InventoryAudit.snapshot("productId", i.getProductId(),
                        "qtySent", i.getQtySent(), "serials", InventoryAudit.serials(i.getSerialsSent()))).toList());
    }

    // ------------------------------------------------------------------ khóa tồn / serial

    /** Khóa dòng tồn của 1 sản phẩm ở kho nguồn và kho đích theo thứ tự warehouseId (tạo dòng kho đích nếu chưa có). */
    private void lockPair(Integer productId, Integer from, Integer to, Map<Integer, StockBalance> src,
            Map<Integer, StockBalance> dst) {
        if (from < to) {
            src.put(productId, lockExisting(productId, from));
            dst.put(productId, lockOrCreate(productId, to));
        } else {
            dst.put(productId, lockOrCreate(productId, to));
            src.put(productId, lockExisting(productId, from));
        }
    }

    private StockBalance lockExisting(Integer productId, Integer warehouseId) {
        return balances.lock(productId, warehouseId).orElseThrow(() -> new BusinessException(ErrorCode.CONFLICT,
                "Không có tồn của sản phẩm " + productId + " tại kho " + warehouseId));
    }

    private StockBalance lockOrCreate(Integer productId, Integer warehouseId) {
        balances.insertIfAbsent(productId, warehouseId);
        return balances.lock(productId, warehouseId).orElseThrow();
    }

    private Map<String, StockItem> lockSerials(List<String> serials) {
        if (serials.isEmpty()) {
            return Map.of();
        }
        Map<String, StockItem> found = items.lockBySerials(serials).stream()
                .collect(Collectors.toMap(StockItem::getSerial, Function.identity()));
        List<String> missing = serials.stream().filter(s -> !found.containsKey(s)).toList();
        if (!missing.isEmpty()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Serial không còn trong hệ thống",
                    Map.of("serials", missing));
        }
        return found;
    }

    /** Serial phải đang IN_TRANSIT theo đúng phiếu này. */
    private Map<String, StockItem> lockInTransit(StockTransfer t, List<String> serials) {
        Map<String, StockItem> units = lockSerials(serials);
        List<String> invalid = serials.stream().filter(s -> {
            StockItem u = units.get(s);
            return u.getStatus() != StockItem.Status.IN_TRANSIT
                    || !StockHold.RefType.TRANSFER.name().equals(u.getCurrentRefType())
                    || !t.getId().equals(u.getCurrentRefId());
        }).toList();
        if (!invalid.isEmpty()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Serial không còn đang chuyển theo phiếu này",
                    Map.of("serials", invalid));
        }
        return units;
    }

    private static void placeAt(StockItem u, Integer warehouseId, StockItem.Status status) {
        u.setStatus(status);
        u.setWarehouseId(warehouseId);
        u.setLastWarehouseId(warehouseId);
        u.setCurrentRefType(null);
        u.setCurrentRefId(null);
    }

    // ------------------------------------------------------------------ giá trị

    /** Giá trị theo giá vốn lúc gửi duyệt: serial theo giá từng đơn vị, không serial theo giá vốn bình quân kho nguồn. */
    private BigDecimal estimateValue(StockTransfer t) {
        List<String> serials = t.getItems().stream().filter(StockTransferItem::hasSerials)
                .flatMap(i -> i.getSerialsSent().stream()).toList();
        Map<String, BigDecimal> costBySerial = serials.isEmpty() ? Map.of() : items.findBySerialIn(serials).stream()
                .collect(Collectors.toMap(StockItem::getSerial, StockItem::getCostPrice));
        BigDecimal total = BigDecimal.ZERO;
        for (StockTransferItem i : t.getItems()) {
            if (i.hasSerials()) {
                for (String s : i.getSerialsSent()) {
                    total = total.add(costBySerial.getOrDefault(s, BigDecimal.ZERO));
                }
            } else {
                BigDecimal avg = balances.findByProductIdAndWarehouseId(i.getProductId(), t.getFromWarehouseId())
                        .map(StockBalance::getAvgCost).orElse(BigDecimal.ZERO);
                total = total.add(avg.multiply(BigDecimal.valueOf(i.getQtySent())));
            }
        }
        return total;
    }

    private static BigDecimal averageCost(List<StockItem> units) {
        return units.stream().map(StockItem::getCostPrice).reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(units.size()), 2, RoundingMode.HALF_UP);
    }

    /** Giá vốn bình quân của các dòng cùng sản phẩm (ghi vào nhật ký biến động theo sản phẩm). */
    private static BigDecimal lineCost(List<StockTransferItem> lines, Integer productId) {
        int qty = 0;
        BigDecimal value = BigDecimal.ZERO;
        for (StockTransferItem i : lines) {
            if (i.getProductId().equals(productId)) {
                qty += i.getQtySent();
                value = value.add(i.getUnitCost().multiply(BigDecimal.valueOf(i.getQtySent())));
            }
        }
        return value.divide(BigDecimal.valueOf(qty), 2, RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------------ catalog

    Map<Integer, JsonNode> loadProducts(List<TransferRequest.Line> lines) {
        List<Integer> ids = lines.stream().map(TransferRequest.Line::productId).distinct().toList();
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

    /** Sản phẩm có serial: số serial = số lượng; không serial: không nhận serial; serial không lặp trong phiếu. */
    static void checkSerials(List<TransferRequest.Line> lines, Map<Integer, JsonNode> products) {
        Set<String> seen = new HashSet<>();
        for (TransferRequest.Line l : lines) {
            JsonNode p = products.get(l.productId());
            int count = l.serialsSent() == null ? 0 : l.serialsSent().size();
            if (p.path("hasSerial").asBoolean() && count != l.qtySent()) {
                throw invalid("serialsSent", "Sản phẩm " + p.path("code").asText() + " có serial: cần đúng "
                        + l.qtySent() + " serial");
            }
            if (!p.path("hasSerial").asBoolean() && count > 0) {
                throw invalid("serialsSent", "Sản phẩm " + p.path("code").asText() + " không quản lý serial");
            }
            if (l.serialsSent() != null) {
                for (String serial : l.serialsSent()) {
                    if (!seen.add(serial.trim())) {
                        throw invalid("serialsSent", "Serial bị lặp trong phiếu: " + serial.trim());
                    }
                }
            }
        }
    }

    private static Map<String, Object> snapshot(JsonNode p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", p.path("code").asText());
        m.put("name", p.path("name").asText());
        m.put("unit", p.path("unit").asText());
        m.put("hasSerial", p.path("hasSerial").asBoolean());
        return m;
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

    // ------------------------------------------------------------------ event

    private Map<String, Object> payload(StockTransfer t) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("transferId", t.getId());
        p.put("code", t.getCode());
        p.put("status", t.getStatus().name());
        p.put("fromWarehouseId", t.getFromWarehouseId());
        p.put("toWarehouseId", t.getToWarehouseId());
        p.put("createdBy", t.getCreatedBy());
        p.put("totalValue", t.getTotalValue());
        p.put("expectedDate", t.getExpectedDate() == null ? null : t.getExpectedDate().toString());
        p.put("shippedAt", t.getShippedAt() == null ? null : t.getShippedAt().toString());
        p.put("receivedAt", t.getReceivedAt() == null ? null : t.getReceivedAt().toString());
        p.put("lines", t.getItems().stream().map(i -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("itemId", i.getId());
            m.put("productId", i.getProductId());
            m.put("qtySent", i.getQtySent());
            m.put("qtyReceived", i.getQtyReceived());
            m.put("qtyDamaged", i.getQtyDamaged());
            m.put("unitCost", i.getUnitCost());
            m.put("serialsSent", i.getSerialsSent());
            return m;
        }).toList());
        p.put("discrepancies", t.getDiscrepancies().stream().map(d -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", d.getId());
            m.put("itemId", d.getItem().getId());
            m.put("productId", d.getItem().getProductId());
            m.put("diffType", d.getDiffType().name());
            m.put("qtyDiff", d.getQtyDiff());
            m.put("resolution", d.getResolution().name());
            return m;
        }).toList());
        return p;
    }

    // ------------------------------------------------------------------ tiện ích

    private StockTransfer lock(Integer id) {
        return transfers.lock(id).orElseThrow(TransferService::notFound);
    }

    /** PCK-yyyy-nnnn; INSERT … ON DUPLICATE KEY UPDATE khóa dòng sequence tới hết transaction. */
    String nextCode(int year) {
        transfers.nextSequence(PREFIX, year);
        return "%s-%d-%04d".formatted(PREFIX, year, transfers.currentSequence(PREFIX, year));
    }

    private static void requireStatus(StockTransfer t, String action, StockTransfer.Status... allowed) {
        if (!Set.of(allowed).contains(t.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "Phiếu đang ở trạng thái " + t.getStatus() + ", không " + action + " được");
        }
    }

    private Warehouse requireActive(Integer warehouseId) {
        Warehouse w = warehouses.findById(warehouseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy kho " + warehouseId));
        if (w.getStatus() != Warehouse.Status.ACTIVE) {
            throw new BusinessException(ErrorCode.CONFLICT, "Kho " + w.getCode() + " không ở trạng thái hoạt động");
        }
        return w;
    }

    /**
     * Kho hoạt động và không khóa kiểm kê – mới được thay đổi tồn thực. Khóa S dòng kho tới hết transaction (gọi trước
     * khi khóa dòng tồn) – xem {@link WarehouseRepository#shareLock}.
     */
    private void requireWritable(Integer warehouseId) {
        WarehouseRepository.WarehouseState w = warehouses.shareLock(warehouseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy kho " + warehouseId));
        if (!w.active()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Kho " + w.getCode() + " không ở trạng thái hoạt động");
        }
        if (w.locked()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Kho " + w.getCode() + " đang khóa giao dịch để kiểm kê");
        }
    }

    /**
     * Cột DATE của MySQL nhận năm 1000–9999; ngoài khoảng đó là lỗi của client, không để rơi xuống DB. Ngày đã qua
     * thì phiếu quá hạn ngay khi xuất (cảnh báo TRANSFER_OVERDUE bắn ở lượt quét kế tiếp) nên cũng chặn.
     */
    private void checkDate(LocalDate d) {
        if (d != null && (d.getYear() < 1000 || d.getYear() > 9999)) {
            throw invalid("expectedDate", "Ngày không hợp lệ");
        }
        if (d != null && d.isBefore(LocalDate.now(clock))) {
            throw invalid("expectedDate", "Ngày dự kiến đến không được trước hôm nay");
        }
    }

    /** Phiếu không ghi ngày dự kiến: xuất trước mốc này là quá hạn. */
    private LocalDateTime shippedBefore() {
        return LocalDateTime.now(clock).minusDays(overdueSettings.days());
    }

    /**
     * Cùng quy tắc với cảnh báo TRANSFER_OVERDUE của report-service: đang đi đường và đã qua ngày dự kiến; không
     * ghi ngày dự kiến thì xuất quá TRANSFER_OVERDUE_DAYS ngày. Điều kiện lọc {@code overdue} của
     * {@link StockTransferRepository#search} phải giữ giống hệt. {@code shippedBefore = null}: bỏ qua quy tắc số ngày.
     */
    static boolean isOverdue(StockTransfer t, LocalDate today, LocalDateTime shippedBefore) {
        if (t.getStatus() != StockTransfer.Status.IN_TRANSIT) {
            return false;
        }
        if (t.getExpectedDate() != null) {
            return t.getExpectedDate().isBefore(today);
        }
        return shippedBefore != null && t.getShippedAt() != null && t.getShippedAt().isBefore(shippedBefore);
    }

    /**
     * Kết quả của thao tác ghi (đang giữ khóa phiếu / tồn): không gọi identity. Thao tác duy nhất trả phiếu
     * IN_TRANSIT là {@code ship} – phiếu vừa xuất, TRANSFER_OVERDUE_DAYS ≥ 1 nên chỉ có thể quá hạn theo ngày dự kiến.
     */
    private TransferView view(StockTransfer t) {
        return TransferView.of(t, warehouseNames(), isOverdue(t, LocalDate.now(clock), null), true);
    }

    private Map<Integer, String> warehouseNames() {
        return warehouses.findAll().stream().collect(Collectors.toMap(Warehouse::getId, Warehouse::getName));
    }

    private static TransferDiscrepancy discrepancy(StockTransfer t, StockTransferItem i, TransferDiscrepancy.Type type,
            int qtyDiff) {
        TransferDiscrepancy d = new TransferDiscrepancy();
        d.setTransfer(t);
        d.setItem(i);
        d.setDiffType(type);
        d.setQtyDiff(qtyDiff);
        return d;
    }

    private StockMovement movement(Integer productId, Integer warehouseId, StockMovement.Type type, Integer refId,
            int change, int before, BigDecimal unitCost) {
        StockMovement m = new StockMovement();
        m.setProductId(productId);
        m.setWarehouseId(warehouseId);
        m.setMovementType(type);
        m.setRefType(StockMovement.RefType.TRANSFER);
        m.setRefId(refId);
        m.setQtyChange(change);
        m.setQtyBefore(before);
        m.setQtyAfter(before + change);
        m.setUnitCost(unitCost);
        m.setUserId(currentUserId());
        return m;
    }

    /** Xem phiếu: có quyền ở kho nguồn hoặc kho đích. */
    private static void checkRead(StockTransfer t) {
        UserContext user = UserContextHolder.get();
        if (!user.canAccessWarehouse(t.getFromWarehouseId().longValue())
                && !user.canAccessWarehouse(t.getToWarehouseId().longValue())) {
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

    private static List<String> trimmed(List<String> list) {
        return list == null ? List.of() : list.stream().map(String::trim).toList();
    }

    private static String trimToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    private static BusinessException notFound() {
        return new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy phiếu chuyển kho");
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                Map.of(field, message));
    }
}
