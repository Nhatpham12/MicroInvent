package com.microinvent.inventory.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.event.AuditPayload;
import com.microinvent.common.event.EventTypes;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.PageResponse;
import com.microinvent.inventory.client.CatalogClient;
import com.microinvent.inventory.domain.StockBalance;
import com.microinvent.inventory.domain.StockItem;
import com.microinvent.inventory.domain.StockMovement;
import com.microinvent.inventory.domain.Stocktake;
import com.microinvent.inventory.domain.StocktakeItem;
import com.microinvent.inventory.repository.StockBalanceRepository;
import com.microinvent.inventory.repository.StockItemRepository;
import com.microinvent.inventory.repository.StockMovementRepository;
import com.microinvent.inventory.repository.StocktakeRepository;
import com.microinvent.inventory.repository.WarehouseRepository;
import com.microinvent.inventory.web.dto.StocktakeItemsRequest;
import com.microinvent.inventory.web.dto.StocktakeRequest;
import com.microinvent.inventory.web.dto.StocktakeView;
import com.microinvent.tenant.outbox.OutboxWriter;
import java.math.BigDecimal;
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
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Kiểm kê (SRS 3.6, API #72–78).
 * <ul>
 * <li>Lập phiếu: chụp tồn thực (qty_on_hand – gồm hàng giữ / hỏng, không gồm hàng đang chuyển đến) của từng sản phẩm;
 * tùy chọn khóa giao dịch kho. Mỗi kho chỉ 1 phiếu đang mở.</li>
 * <li>Nhập số đếm: hàng không serial nhập số lượng; hàng có serial quét serial (số đếm = số serial). Mỗi dòng ghi
 * lại số hệ thống = tồn thực lúc đếm, hàng có serial ghi thêm các serial đang ở kho lúc đếm. Phiếu không khóa kho vẫn
 * có giao dịch giữa lúc lập phiếu và lúc đếm; số đếm phản ánh kệ lúc đếm nên phải so với tồn lúc đếm.</li>
 * <li>Duyệt: điều chỉnh tồn thực (nhật ký ADJUST, ref STOCKTAKE, hàng serial 1 dòng / serial), mở khóa kho, ghi event
 * {@code stocktake.completed} và nhật ký thao tác. Hàng không serial cộng / trừ (số đếm − số lúc đếm) vào tồn hiện tại –
 * giao dịch sau lúc đếm đã nằm trong tồn hiện tại nên không bị tính 2 lần. Hàng có serial: serial ở kho lúc đếm mà
 * không quét thấy và vẫn còn ở kho → LOST; serial đã LOST lúc đếm mà quét thấy → nhập lại kho. Serial nhập sau lúc
 * đếm, hoặc quét thấy rồi xuất đi sau đó, không bị đụng tới.</li>
 * <li>Hủy: mở khóa kho, không đổi tồn.</li>
 * </ul>
 * Khóa giao dịch: lập / duyệt / hủy khóa X dòng kho; mọi thao tác đổi tồn thực khóa S dòng kho trước khi khóa dòng tồn
 * ({@link WarehouseRepository#shareLock}). Vì vậy lúc chụp tồn không còn thao tác nào đang ghi dở, và thao tác đến sau
 * thấy cờ khóa. Thứ tự khóa: phiếu → kho → dòng tồn (productId tăng dần) → serial.
 */
@Service
@Transactional
public class StocktakeService {

    static final String PREFIX = "PKK";
    static final String AGGREGATE = "STOCKTAKE";
    static final String SERVICE = "inventory-service";
    /** Giới hạn id mỗi lần gọi POST /internal/products/batch của catalog-service. */
    private static final int CATALOG_BATCH = 500;
    private static final Set<StockItem.Status> IN_WAREHOUSE = Set.of(StockItem.Status.AVAILABLE,
            StockItem.Status.HOLD, StockItem.Status.DAMAGED);

    private final StocktakeRepository stocktakes;
    private final WarehouseRepository warehouses;
    private final StockBalanceRepository balances;
    private final StockItemRepository items;
    private final StockMovementRepository movements;
    private final CatalogClient catalog;
    private final OutboxWriter outbox;
    private final Clock clock;
    private final InventoryAudit audit;

    public StocktakeService(StocktakeRepository stocktakes, WarehouseRepository warehouses,
            StockBalanceRepository balances, StockItemRepository items, StockMovementRepository movements,
            CatalogClient catalog, OutboxWriter outbox, Clock clock, InventoryAudit audit) {
        this.audit = audit;
        this.stocktakes = stocktakes;
        this.warehouses = warehouses;
        this.balances = balances;
        this.items = items;
        this.movements = movements;
        this.catalog = catalog;
        this.outbox = outbox;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ tra cứu

    @Transactional(readOnly = true)
    public PageResponse<StocktakeView> list(Integer warehouseId, Stocktake.Status status, Pageable pageable) {
        UserContext user = UserContextHolder.get();
        if (warehouseId != null) {
            checkAccess(warehouseId);
        }
        Set<Integer> mine = user.warehouseIds().stream().map(Long::intValue).collect(Collectors.toSet());
        Set<Integer> ids = mine.isEmpty() ? Set.of(-1) : mine; // tránh "IN ()" rỗng
        Map<Integer, String> names = warehouseNames();
        return PageResponse.of(stocktakes.search(user.allWarehouses(), ids, warehouseId, status, pageable)
                .map(s -> StocktakeView.of(s, names.get(s.getWarehouseId()), false)));
    }

    @Transactional(readOnly = true)
    public StocktakeView get(Integer id) {
        Stocktake s = stocktakes.findById(id).orElseThrow(StocktakeService::notFound);
        checkAccess(s.getWarehouseId());
        return view(s);
    }

    // ------------------------------------------------------------------ lập phiếu

    /**
     * READ COMMITTED: sau khi khóa X dòng kho, đọc tồn thấy đúng số các thao tác vừa commit (REPEATABLE READ có thể đọc
     * snapshot cũ hơn). Gọi catalog trước khi khóa kho.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StocktakeView create(StocktakeRequest req) {
        Integer warehouseId = req.warehouseId();
        checkAccess(warehouseId);
        boolean wholeWarehouse = req.productIds() == null || req.productIds().isEmpty();
        List<Integer> productIds = wholeWarehouse ? balances.findProductIdsInStock(warehouseId)
                : req.productIds().stream().distinct().sorted().toList();
        Map<Integer, JsonNode> products = loadProducts(productIds);
        if (!wholeWarehouse) {
            List<Integer> unknown = productIds.stream().filter(p -> !products.containsKey(p)).toList();
            if (!unknown.isEmpty()) {
                throw invalid("productIds", "Sản phẩm không tồn tại: " + unknown);
            }
        }

        WarehouseRepository.WarehouseState w = warehouses.exclusiveLock(warehouseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy kho " + warehouseId));
        if (!w.active()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Kho " + w.getCode() + " không ở trạng thái hoạt động");
        }
        List<String> open = stocktakes.findOpenCodes(warehouseId);
        if (!open.isEmpty()) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "Kho " + w.getCode() + " đang có phiếu kiểm kê chưa xong: " + String.join(", ", open));
        }
        if (wholeWarehouse) {
            productIds = balances.findProductIdsInStock(warehouseId); // đọc lại sau khi khóa kho
        }
        if (productIds.isEmpty()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Kho " + w.getCode() + " không có hàng để kiểm kê");
        }

        Stocktake s = new Stocktake();
        s.setCode(nextCode(LocalDate.now(clock).getYear()));
        s.setWarehouseId(warehouseId);
        s.setLockTransactions(Boolean.TRUE.equals(req.lockTransactions()));
        s.setCreatedBy(currentUserId());
        s.setStartedAt(LocalDateTime.now(clock));
        s.setNote(trimToNull(req.note()));
        for (Integer productId : productIds) {
            JsonNode p = products.get(productId);
            StocktakeItem i = new StocktakeItem();
            i.setStocktake(s);
            i.setProductId(productId);
            i.setProductSnapshot(p == null ? null : snapshot(p));
            // sản phẩm mới nhập vào kho giữa 2 lần đọc (chưa có trong catalog đã tải): đã từng nhập serial = có serial
            i.setHasSerial(p != null ? p.path("hasSerial").asBoolean() : items.existsByProductId(productId));
            i.setSystemQty(balances.findByProductIdAndWarehouseId(productId, warehouseId)
                    .map(StockBalance::getQtyOnHand).orElse(0));
            s.getItems().add(i);
        }
        if (s.isLockTransactions()) {
            warehouses.setStocktakeLocked(warehouseId, true);
        }
        stocktakes.save(s);
        audit.record("CREATE", AGGREGATE, s.getId(), warehouseId, null, InventoryAudit.snapshot("code", s.getCode(),
                "status", s.getStatus(), "lockTransactions", s.isLockTransactions(), "totalLines", s.getItems().size()));
        return view(s);
    }

    // ------------------------------------------------------------------ nhập số đếm

    /**
     * DRAFT / COUNTING → COUNTING. Chỉ ghi các dòng gửi lên; gửi lại 1 dòng thì ghi đè số đếm cũ và lấy lại số hệ thống.
     * READ COMMITTED: số hệ thống / serial ở kho đọc theo lúc đếm, không theo snapshot đầu transaction.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StocktakeView updateItems(Integer id, StocktakeItemsRequest req) {
        Stocktake s = lock(id);
        checkAccess(s.getWarehouseId());
        requireStatus(s, "nhập số đếm", Stocktake.Status.DRAFT, Stocktake.Status.COUNTING);
        Map<Integer, StocktakeItem> byProduct = s.getItems().stream()
                .collect(Collectors.toMap(StocktakeItem::getProductId, Function.identity()));

        Map<Integer, StocktakeItemsRequest.Line> lines = new LinkedHashMap<>();
        for (StocktakeItemsRequest.Line l : req.items()) {
            if (!byProduct.containsKey(l.productId())) {
                throw invalid("items", "Sản phẩm " + l.productId() + " không có trong phiếu kiểm kê");
            }
            if (lines.put(l.productId(), l) != null) {
                throw invalid("items", "Sản phẩm " + l.productId() + " bị khai 2 lần");
            }
        }
        Map<Integer, List<String>> serialsByProduct = new HashMap<>();
        for (StocktakeItemsRequest.Line l : lines.values()) {
            StocktakeItem i = byProduct.get(l.productId());
            String label = label(i);
            List<String> serials = l.scannedSerials() == null ? null
                    : l.scannedSerials().stream().map(String::trim).toList();
            if (!i.isHasSerial()) {
                if (serials != null && !serials.isEmpty()) {
                    throw invalid("scannedSerials", label + " không quản lý serial");
                }
                if (l.actualQty() == null) {
                    throw invalid("actualQty", label + ": thiếu số đếm");
                }
                continue;
            }
            if (serials == null) {
                throw invalid("scannedSerials", label + " có serial: cần danh sách serial quét được");
            }
            if (new HashSet<>(serials).size() != serials.size()) {
                throw invalid("scannedSerials", label + ": serial quét bị lặp");
            }
            if (l.actualQty() != null && l.actualQty() != serials.size()) {
                throw invalid("actualQty", label + ": số đếm phải bằng số serial quét (" + serials.size() + ")");
            }
            serialsByProduct.put(l.productId(), serials);
        }
        checkScannedSerials(s, byProduct, serialsByProduct);

        LocalDateTime now = LocalDateTime.now(clock);
        for (StocktakeItemsRequest.Line l : lines.values()) {
            StocktakeItem i = byProduct.get(l.productId());
            List<String> serials = serialsByProduct.get(l.productId());
            i.setSystemQty(balances.findByProductIdAndWarehouseId(l.productId(), s.getWarehouseId())
                    .map(StockBalance::getQtyOnHand).orElse(0));
            i.setSerialsExpected(i.isHasSerial()
                    ? items.findSerialsInWarehouse(l.productId(), s.getWarehouseId()) : null);
            i.setActualQty(serials != null ? serials.size() : l.actualQty());
            i.setScannedSerials(serials);
            i.setCountedAt(now);
            i.setNote(trimToNull(l.note()));
        }
        Stocktake.Status old = s.getStatus();
        s.setStatus(Stocktake.Status.COUNTING);
        audit.record("COUNT", AGGREGATE, s.getId(), s.getWarehouseId(), InventoryAudit.snapshot("status", old),
                InventoryAudit.snapshot("code", s.getCode(), "status", s.getStatus(), "lines",
                        lines.keySet().stream().map(p -> byProduct.get(p)).map(i -> InventoryAudit.snapshot(
                                "productId", i.getProductId(), "actualQty", i.getActualQty(), "serials",
                                InventoryAudit.serials(i.getScannedSerials()))).toList()));
        return view(s);
    }

    /**
     * Serial quét: không trùng giữa các dòng, có trong hệ thống, đúng sản phẩm, và đang nằm ở kho này (có thể / đang giữ
     * / hỏng) hoặc đã ghi nhận mất (tìm lại được). Serial đang ở kho khác / đã bán / đang thuê / đang chuyển → 400.
     */
    private void checkScannedSerials(Stocktake s, Map<Integer, StocktakeItem> byProduct,
            Map<Integer, List<String>> serialsByProduct) {
        Map<String, Integer> owner = new HashMap<>();
        for (StocktakeItem i : byProduct.values()) {
            if (!serialsByProduct.containsKey(i.getProductId()) && i.getScannedSerials() != null) {
                i.getScannedSerials().forEach(serial -> owner.put(serial, i.getProductId()));
            }
        }
        List<String> all = new ArrayList<>();
        for (Map.Entry<Integer, List<String>> e : serialsByProduct.entrySet()) {
            for (String serial : e.getValue()) {
                Integer other = owner.put(serial, e.getKey());
                if (other != null) {
                    throw invalid("scannedSerials", "Serial " + serial + " đã quét ở sản phẩm " + other);
                }
                all.add(serial);
            }
        }
        if (all.isEmpty()) {
            return;
        }
        Map<String, StockItem> found = items.findBySerialIn(all).stream()
                .collect(Collectors.toMap(StockItem::getSerial, Function.identity()));
        List<String> unknown = new ArrayList<>();
        List<String> wrongProduct = new ArrayList<>();
        List<String> elsewhere = new ArrayList<>();
        for (Map.Entry<Integer, List<String>> e : serialsByProduct.entrySet()) {
            for (String serial : e.getValue()) {
                StockItem u = found.get(serial);
                if (u == null) {
                    unknown.add(serial);
                } else if (!u.getProductId().equals(e.getKey())) {
                    wrongProduct.add(serial);
                } else if (!countable(u, s.getWarehouseId())) {
                    elsewhere.add(serial + " (" + u.getStatus() + ")");
                }
            }
        }
        if (!unknown.isEmpty()) {
            throw invalid("scannedSerials", "Serial chưa có trong hệ thống (nhập qua phiếu nhập): " + unknown);
        }
        if (!wrongProduct.isEmpty()) {
            throw invalid("scannedSerials", "Serial không thuộc sản phẩm của dòng: " + wrongProduct);
        }
        if (!elsewhere.isEmpty()) {
            throw invalid("scannedSerials", "Serial không nằm ở kho này: " + elsewhere);
        }
    }

    /** Serial có thể nằm trong kho lúc kiểm: đang ở kho này, hoặc đã ghi nhận mất. */
    private static boolean countable(StockItem u, Integer warehouseId) {
        return u.getStatus() == StockItem.Status.LOST
                || (warehouseId.equals(u.getWarehouseId()) && IN_WAREHOUSE.contains(u.getStatus()));
    }

    // ------------------------------------------------------------------ gửi duyệt / duyệt / hủy

    /** DRAFT / COUNTING → PENDING_APPROVAL; mọi dòng phải đã đếm. */
    public StocktakeView submit(Integer id) {
        Stocktake s = lock(id);
        checkAccess(s.getWarehouseId());
        requireStatus(s, "gửi duyệt", Stocktake.Status.DRAFT, Stocktake.Status.COUNTING);
        List<String> uncounted = s.getItems().stream().filter(i -> i.getActualQty() == null).map(this::label)
                .toList();
        if (!uncounted.isEmpty()) {
            throw invalid("items", "Còn " + uncounted.size() + " sản phẩm chưa đếm: "
                    + String.join(", ", uncounted.subList(0, Math.min(10, uncounted.size())))
                    + (uncounted.size() > 10 ? "…" : ""));
        }
        Stocktake.Status old = s.getStatus();
        s.setStatus(Stocktake.Status.PENDING_APPROVAL);
        audit.record("SUBMIT", AGGREGATE, s.getId(), s.getWarehouseId(), InventoryAudit.snapshot("status", old),
                InventoryAudit.snapshot("code", s.getCode(), "status", s.getStatus()));
        return view(s);
    }

    /** PENDING_APPROVAL → COMPLETED: điều chỉnh tồn từng dòng (xem mô tả lớp), mở khóa kho. */
    public StocktakeView approve(Integer id) {
        Stocktake s = lock(id);
        checkAccess(s.getWarehouseId());
        requireStatus(s, "duyệt", Stocktake.Status.PENDING_APPROVAL);
        Integer warehouseId = s.getWarehouseId();
        WarehouseRepository.WarehouseState w = warehouses.exclusiveLock(warehouseId).orElseThrow();
        if (!w.active()) {
            throw new BusinessException(ErrorCode.CONFLICT, "Kho " + w.getCode() + " không ở trạng thái hoạt động");
        }
        Map<Integer, BigDecimal> valueByProduct = new LinkedHashMap<>();
        for (StocktakeItem i : s.getItems()) { // @OrderBy productId – khóa dòng tồn theo productId tăng dần
            balances.insertIfAbsent(i.getProductId(), warehouseId);
            StockBalance b = balances.lock(i.getProductId(), warehouseId).orElseThrow();
            List<StockMovement> written = i.isHasSerial() ? adjustSerials(s, i, b) : adjustQty(s, i, b);
            valueByProduct.put(i.getProductId(), written.stream()
                    .map(m -> m.getUnitCost().multiply(BigDecimal.valueOf(m.getQtyChange())))
                    .reduce(BigDecimal.ZERO, BigDecimal::add));
        }
        if (s.isLockTransactions()) {
            warehouses.setStocktakeLocked(warehouseId, false);
        }
        s.setStatus(Stocktake.Status.COMPLETED);
        s.setApprovedBy(currentUserId());
        s.setCompletedAt(LocalDateTime.now(clock));
        publishCompleted(s, valueByProduct);
        return view(s);
    }

    /**
     * Event {@code stocktake.completed} (thông báo cho MANAGER, đối chiếu) và nhật ký thao tác {@code audit.log}
     * (report-service ghi audit_logs) – ghi outbox cùng transaction với điều chỉnh tồn.
     */
    private void publishCompleted(Stocktake s, Map<Integer, BigDecimal> valueByProduct) {
        List<Map<String, Object>> lines = new ArrayList<>();
        int diffLines = 0;
        for (StocktakeItem i : s.getItems()) {
            if (i.getAdjustedQty() != 0 || i.getSerialsMissing() != null || i.getSerialsFound() != null) {
                diffLines++;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("productId", i.getProductId());
            m.put("systemQty", i.getSystemQty());
            m.put("actualQty", i.getActualQty());
            m.put("adjustedQty", i.getAdjustedQty());
            m.put("diffValue", valueByProduct.get(i.getProductId()));
            m.put("serialsMissing", i.getSerialsMissing());
            m.put("serialsFound", i.getSerialsFound());
            lines.add(m);
        }
        BigDecimal totalDiffValue = valueByProduct.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("stocktakeId", s.getId());
        payload.put("code", s.getCode());
        payload.put("warehouseId", s.getWarehouseId());
        payload.put("lockTransactions", s.isLockTransactions());
        payload.put("createdBy", s.getCreatedBy());
        payload.put("approvedBy", s.getApprovedBy());
        payload.put("completedAt", s.getCompletedAt().toString());
        payload.put("totalLines", s.getItems().size());
        payload.put("diffLines", diffLines);
        payload.put("totalDiffValue", totalDiffValue);
        payload.put("lines", lines);
        outbox.append(EventTypes.STOCKTAKE_COMPLETED, AGGREGATE, s.getId(), payload);

        UserContext user = UserContextHolder.get();
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("code", s.getCode());
        after.put("status", s.getStatus().name());
        after.put("diffLines", diffLines);
        after.put("totalDiffValue", totalDiffValue);
        outbox.append(EventTypes.AUDIT_LOG, AGGREGATE, s.getId(), new AuditPayload(user.userId(), user.username(),
                s.getWarehouseId().longValue(), SERVICE, "APPROVE", AGGREGATE, String.valueOf(s.getId()),
                Map.of("code", s.getCode(), "status", Stocktake.Status.PENDING_APPROVAL.name()), after, null).toMap());
    }

    /**
     * Hàng không serial: cộng / trừ (số đếm − tồn lúc đếm) vào tồn hiện tại. Không được trừ xuống dưới hàng đang giữ +
     * hỏng. Hàng thừa ghi theo giá vốn bình quân của kho; kho chưa có giá vốn (chưa từng nhập sản phẩm) thì lấy giá ở
     * {@link #surplusCost} và tính lại giá vốn bình quân. Trả các dòng nhật ký đã ghi.
     */
    private List<StockMovement> adjustQty(Stocktake s, StocktakeItem i, StockBalance b) {
        int delta = i.getActualQty() - i.getSystemQty();
        i.setAdjustedQty(delta);
        if (delta == 0) {
            return List.of();
        }
        int before = b.getQtyOnHand();
        int after = before + delta;
        int reserved = b.getQtyHold() + b.getQtyDamaged();
        if (after < reserved) {
            throw new BusinessException(ErrorCode.CONFLICT, label(i) + ": tồn sau điều chỉnh (" + after
                    + ") thấp hơn hàng đang giữ + hỏng (" + reserved + "), hãy nhả giữ / xử lý hàng hỏng trước");
        }
        BigDecimal unitCost = b.getAvgCost();
        if (delta > 0 && unitCost.signum() == 0) {
            unitCost = surplusCost(s, i);
            b.setAvgCost(InternalStockService.weightedAverage(b.getAvgCost(), before, unitCost, delta));
        }
        b.setQtyOnHand(after);
        return List.of(movements.save(movement(s, i.getProductId(), delta, before, unitCost, null)));
    }

    /**
     * Giá cho hàng thừa khi kho kiểm chưa có giá vốn: giá vốn bình quân của sản phẩm ở các kho khác, không có thì giá
     * nhập mặc định của catalog chụp lúc lập phiếu, không có nữa thì 0.
     */
    private BigDecimal surplusCost(Stocktake s, StocktakeItem i) {
        BigDecimal elsewhere = balances.avgCostElsewhere(i.getProductId(), s.getWarehouseId());
        if (elsewhere != null) {
            return elsewhere;
        }
        Object priceIn = i.getProductSnapshot() == null ? null : i.getProductSnapshot().get("defaultPriceIn");
        return priceIn == null ? BigDecimal.ZERO : new BigDecimal(priceIn.toString());
    }

    /**
     * Hàng có serial, so trong các serial ở kho lúc đếm ({@code serialsExpected}):
     * <ul>
     * <li>ở kho lúc đếm, không quét thấy, vẫn còn ở kho → LOST (trừ tồn; hàng hỏng trừ cả qty_damaged). Đang giữ cho
     * chứng từ → 409, phải xử lý chứng từ trước.</li>
     * <li>quét thấy mà lúc đếm không ở kho (đang LOST) → về kho AVAILABLE; không còn LOST nữa → 409, quét lại.</li>
     * <li>serial nhập sau lúc đếm, serial đã quét rồi rời kho sau đó: không đụng tới.</li>
     * </ul>
     * Ghi 1 dòng nhật ký / serial (có stock_item_id) để tra lịch sử theo serial. Trả các dòng nhật ký đã ghi.
     */
    private List<StockMovement> adjustSerials(Stocktake s, StocktakeItem i, StockBalance b) {
        Integer warehouseId = s.getWarehouseId();
        Set<String> scanned = i.getScannedSerials() == null ? Set.of() : new HashSet<>(i.getScannedSerials());
        Set<String> expected = i.getSerialsExpected() == null ? Set.of() : new HashSet<>(i.getSerialsExpected());
        Map<String, StockItem> inWarehouse = new LinkedHashMap<>();
        items.lockInWarehouse(i.getProductId(), warehouseId).forEach(u -> inWarehouse.put(u.getSerial(), u));
        List<StockItem> missing = inWarehouse.values().stream()
                .filter(u -> expected.contains(u.getSerial()) && !scanned.contains(u.getSerial())).toList();
        List<String> foundSerials = scanned.stream()
                .filter(serial -> !expected.contains(serial) && !inWarehouse.containsKey(serial)).sorted().toList();
        List<StockItem> found = foundSerials.isEmpty() ? List.of() : items.lockBySerials(foundSerials);

        List<String> held = missing.stream().filter(u -> u.getStatus() == StockItem.Status.HOLD)
                .map(u -> u.getSerial() + " (" + u.getCurrentRefType() + " #" + u.getCurrentRefId() + ")").toList();
        if (!held.isEmpty()) {
            throw new BusinessException(ErrorCode.CONFLICT, label(i)
                    + ": serial đang giữ cho chứng từ nhưng không quét thấy, hãy xử lý chứng từ trước",
                    Map.of("serials", held));
        }
        List<String> changed = new ArrayList<>(foundSerials);
        found.stream().filter(u -> u.getProductId().equals(i.getProductId()) && u.getStatus() == StockItem.Status.LOST)
                .forEach(u -> changed.remove(u.getSerial()));
        if (!changed.isEmpty()) {
            throw new BusinessException(ErrorCode.CONFLICT, label(i)
                    + ": serial quét được đã đổi trạng thái sau khi đếm, hãy quét lại", Map.of("serials", changed));
        }

        int start = b.getQtyOnHand();
        List<StockMovement> written = new ArrayList<>();
        for (StockItem u : missing) {
            int before = b.getQtyOnHand();
            b.setAvgCost(InternalStockService.weightedAverageAfterRemoval(b.getAvgCost(), before, u.getCostPrice(), 1));
            b.setQtyOnHand(before - 1);
            if (u.getStatus() == StockItem.Status.DAMAGED) {
                b.setQtyDamaged(b.getQtyDamaged() - 1);
            }
            u.setStatus(StockItem.Status.LOST);
            u.setWarehouseId(null);
            u.setLastWarehouseId(warehouseId);
            u.setCurrentRefType(null);
            u.setCurrentRefId(null);
            written.add(movements.save(movement(s, i.getProductId(), -1, before, u.getCostPrice(), u.getId())));
        }
        for (StockItem u : found) {
            int before = b.getQtyOnHand();
            b.setAvgCost(InternalStockService.weightedAverage(b.getAvgCost(), before, u.getCostPrice(), 1));
            b.setQtyOnHand(before + 1);
            u.setStatus(StockItem.Status.AVAILABLE);
            u.setWarehouseId(warehouseId);
            u.setLastWarehouseId(warehouseId);
            u.setCurrentRefType(null);
            u.setCurrentRefId(null);
            written.add(movements.save(movement(s, i.getProductId(), 1, before, u.getCostPrice(), u.getId())));
        }
        i.setAdjustedQty(b.getQtyOnHand() - start);
        i.setSerialsMissing(missing.isEmpty() ? null : missing.stream().map(StockItem::getSerial).toList());
        i.setSerialsFound(found.isEmpty() ? null : found.stream().map(StockItem::getSerial).sorted().toList());
        return written;
    }

    /** Hủy khi chưa duyệt; mở khóa kho, không đổi tồn. */
    public StocktakeView cancel(Integer id) {
        Stocktake s = lock(id);
        checkAccess(s.getWarehouseId());
        requireStatus(s, "hủy (chỉ hủy được phiếu chưa duyệt)", Stocktake.Status.DRAFT, Stocktake.Status.COUNTING,
                Stocktake.Status.PENDING_APPROVAL);
        warehouses.exclusiveLock(s.getWarehouseId());
        if (s.isLockTransactions()) {
            warehouses.setStocktakeLocked(s.getWarehouseId(), false);
        }
        Stocktake.Status old = s.getStatus();
        s.setStatus(Stocktake.Status.CANCELLED);
        s.setCompletedAt(LocalDateTime.now(clock));
        audit.record("CANCEL", AGGREGATE, s.getId(), s.getWarehouseId(), InventoryAudit.snapshot("status", old),
                InventoryAudit.snapshot("code", s.getCode(), "status", s.getStatus()));
        return view(s);
    }

    // ------------------------------------------------------------------ catalog

    /** Sản phẩm theo id (kể cả đã xóa mềm – hàng vẫn có thể còn trong kho); gọi theo từng lô 500 id. */
    private Map<Integer, JsonNode> loadProducts(List<Integer> ids) {
        Map<Integer, JsonNode> result = new HashMap<>();
        for (int from = 0; from < ids.size(); from += CATALOG_BATCH) {
            List<Integer> chunk = ids.subList(from, Math.min(ids.size(), from + CATALOG_BATCH));
            JsonNode data = TransferService.downstream(() -> catalog.products(new CatalogClient.ProductIds(chunk)))
                    .path("data");
            for (JsonNode p : data.path("products")) {
                result.put(p.path("id").asInt(), p);
            }
        }
        return result;
    }

    private static Map<String, Object> snapshot(JsonNode p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", p.path("code").asText());
        m.put("name", p.path("name").asText());
        m.put("unit", p.path("unit").asText());
        if (p.path("defaultPriceIn").isNumber()) {
            m.put("defaultPriceIn", p.path("defaultPriceIn").decimalValue());
        }
        return m;
    }

    // ------------------------------------------------------------------ tiện ích

    private Stocktake lock(Integer id) {
        return stocktakes.lock(id).orElseThrow(StocktakeService::notFound);
    }

    /** PKK-yyyy-nnnn; INSERT … ON DUPLICATE KEY UPDATE khóa dòng sequence tới hết transaction. */
    private String nextCode(int year) {
        stocktakes.nextSequence(PREFIX, year);
        return "%s-%d-%04d".formatted(PREFIX, year, stocktakes.currentSequence(PREFIX, year));
    }

    private static void requireStatus(Stocktake s, String action, Stocktake.Status... allowed) {
        if (!Set.of(allowed).contains(s.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "Phiếu đang ở trạng thái " + s.getStatus() + ", không " + action + " được");
        }
    }

    private StockMovement movement(Stocktake s, Integer productId, int change, int before, BigDecimal unitCost,
            Long stockItemId) {
        StockMovement m = new StockMovement();
        m.setProductId(productId);
        m.setWarehouseId(s.getWarehouseId());
        m.setStockItemId(stockItemId);
        m.setMovementType(StockMovement.Type.ADJUST);
        m.setRefType(StockMovement.RefType.STOCKTAKE);
        m.setRefId(s.getId());
        m.setQtyChange(change);
        m.setQtyBefore(before);
        m.setQtyAfter(before + change);
        m.setUnitCost(unitCost);
        m.setUserId(currentUserId());
        return m;
    }

    private String label(StocktakeItem i) {
        Object code = i.getProductSnapshot() == null ? null : i.getProductSnapshot().get("code");
        return "Sản phẩm " + (code != null ? code : i.getProductId());
    }

    private StocktakeView view(Stocktake s) {
        return StocktakeView.of(s, warehouses.findById(s.getWarehouseId()).map(w -> w.getName()).orElse(null), true);
    }

    private Map<Integer, String> warehouseNames() {
        Map<Integer, String> names = new HashMap<>();
        warehouses.findAll().forEach(w -> names.put(w.getId(), w.getName()));
        return names;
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
        return new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy phiếu kiểm kê");
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                Map.of(field, message));
    }
}
