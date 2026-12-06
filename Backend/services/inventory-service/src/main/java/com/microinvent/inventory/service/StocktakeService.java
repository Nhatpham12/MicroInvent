package com.microinvent.inventory.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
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
 * <li>Nhập số đếm: hàng không serial nhập số lượng; hàng có serial quét serial (số đếm = số serial).</li>
 * <li>Duyệt: điều chỉnh tồn thực (nhật ký ADJUST, ref STOCKTAKE) rồi mở khóa kho. Hàng không serial cộng / trừ đúng
 * phần lệch (số đếm − số chụp) vào tồn hiện tại. Hàng có serial so serial quét với serial đang ở kho lúc duyệt:
 * không quét thấy → ghi nhận mất (LOST), quét thấy serial đã mất → nhập lại kho.</li>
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
    private final Clock clock;

    public StocktakeService(StocktakeRepository stocktakes, WarehouseRepository warehouses,
            StockBalanceRepository balances, StockItemRepository items, StockMovementRepository movements,
            CatalogClient catalog, Clock clock) {
        this.stocktakes = stocktakes;
        this.warehouses = warehouses;
        this.balances = balances;
        this.items = items;
        this.movements = movements;
        this.catalog = catalog;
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
        return view(stocktakes.save(s));
    }

    // ------------------------------------------------------------------ nhập số đếm

    /** DRAFT / COUNTING → COUNTING. Chỉ ghi các dòng gửi lên; gửi lại 1 dòng thì ghi đè số đếm cũ. */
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

        for (StocktakeItemsRequest.Line l : lines.values()) {
            StocktakeItem i = byProduct.get(l.productId());
            List<String> serials = serialsByProduct.get(l.productId());
            i.setActualQty(serials != null ? serials.size() : l.actualQty());
            i.setScannedSerials(serials);
            i.setNote(trimToNull(l.note()));
        }
        s.setStatus(Stocktake.Status.COUNTING);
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
        s.setStatus(Stocktake.Status.PENDING_APPROVAL);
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
        for (StocktakeItem i : s.getItems()) { // @OrderBy productId – khóa dòng tồn theo productId tăng dần
            balances.insertIfAbsent(i.getProductId(), warehouseId);
            StockBalance b = balances.lock(i.getProductId(), warehouseId).orElseThrow();
            if (i.isHasSerial()) {
                adjustSerials(s, i, b);
            } else {
                adjustQty(s, i, b);
            }
        }
        if (s.isLockTransactions()) {
            warehouses.setStocktakeLocked(warehouseId, false);
        }
        s.setStatus(Stocktake.Status.COMPLETED);
        s.setApprovedBy(currentUserId());
        s.setCompletedAt(LocalDateTime.now(clock));
        return view(s);
    }

    /** Hàng không serial: cộng / trừ phần lệch so với số đã chụp. Không được trừ xuống dưới hàng đang giữ + hỏng. */
    private void adjustQty(Stocktake s, StocktakeItem i, StockBalance b) {
        int delta = i.getActualQty() - i.getSystemQty();
        i.setAdjustedQty(delta);
        if (delta == 0) {
            return;
        }
        int before = b.getQtyOnHand();
        int after = before + delta;
        int reserved = b.getQtyHold() + b.getQtyDamaged();
        if (after < reserved) {
            throw new BusinessException(ErrorCode.CONFLICT, label(i) + ": tồn sau điều chỉnh (" + after
                    + ") thấp hơn hàng đang giữ + hỏng (" + reserved + "), hãy nhả giữ / xử lý hàng hỏng trước");
        }
        b.setQtyOnHand(after);
        movements.save(movement(s, i.getProductId(), delta, before, b.getAvgCost(), null));
    }

    /**
     * Hàng có serial: so serial quét với serial đang ở kho lúc duyệt. Serial không quét thấy → LOST (trừ tồn, hàng hỏng
     * thì trừ cả qty_damaged); serial đang giữ cho chứng từ mà không thấy → 409, phải xử lý chứng từ trước. Serial đã
     * LOST mà quét thấy → về kho, AVAILABLE.
     */
    private void adjustSerials(Stocktake s, StocktakeItem i, StockBalance b) {
        Integer warehouseId = s.getWarehouseId();
        Set<String> scanned = i.getScannedSerials() == null ? Set.of() : new HashSet<>(i.getScannedSerials());
        Map<String, StockItem> inWarehouse = new LinkedHashMap<>();
        items.lockInWarehouse(i.getProductId(), warehouseId).forEach(u -> inWarehouse.put(u.getSerial(), u));
        List<StockItem> missing = inWarehouse.values().stream().filter(u -> !scanned.contains(u.getSerial()))
                .toList();
        List<String> foundSerials = scanned.stream().filter(serial -> !inWarehouse.containsKey(serial)).sorted()
                .toList();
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

        int before = b.getQtyOnHand();
        if (!missing.isEmpty()) {
            BigDecimal cost = averageCost(missing);
            int damaged = (int) missing.stream().filter(u -> u.getStatus() == StockItem.Status.DAMAGED).count();
            b.setAvgCost(InternalStockService.weightedAverageAfterRemoval(b.getAvgCost(), before, cost,
                    missing.size()));
            b.setQtyOnHand(before - missing.size());
            b.setQtyDamaged(b.getQtyDamaged() - damaged);
            for (StockItem u : missing) {
                u.setStatus(StockItem.Status.LOST);
                u.setWarehouseId(null);
                u.setLastWarehouseId(warehouseId);
                u.setCurrentRefType(null);
                u.setCurrentRefId(null);
            }
            movements.save(movement(s, i.getProductId(), -missing.size(), before, cost,
                    missing.size() == 1 ? missing.get(0).getId() : null));
        }
        if (!found.isEmpty()) {
            int mid = b.getQtyOnHand();
            BigDecimal cost = averageCost(found);
            b.setAvgCost(InternalStockService.weightedAverage(b.getAvgCost(), mid, cost, found.size()));
            b.setQtyOnHand(mid + found.size());
            for (StockItem u : found) {
                u.setStatus(StockItem.Status.AVAILABLE);
                u.setWarehouseId(warehouseId);
                u.setLastWarehouseId(warehouseId);
                u.setCurrentRefType(null);
                u.setCurrentRefId(null);
            }
            movements.save(movement(s, i.getProductId(), found.size(), mid, cost,
                    found.size() == 1 ? found.get(0).getId() : null));
        }
        i.setAdjustedQty(b.getQtyOnHand() - before);
        i.setSerialsMissing(missing.isEmpty() ? null : missing.stream().map(StockItem::getSerial).toList());
        i.setSerialsFound(found.isEmpty() ? null : found.stream().map(StockItem::getSerial).sorted().toList());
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
        s.setStatus(Stocktake.Status.CANCELLED);
        s.setCompletedAt(LocalDateTime.now(clock));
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

    private static BigDecimal averageCost(List<StockItem> units) {
        return units.stream().map(StockItem::getCostPrice).reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(units.size()), 2, RoundingMode.HALF_UP);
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
