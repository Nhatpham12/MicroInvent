package com.microinvent.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.inventory.client.CatalogClient;
import com.microinvent.inventory.client.SettingsClient;
import com.microinvent.inventory.domain.StockBalance;
import com.microinvent.inventory.domain.StockHold;
import com.microinvent.inventory.domain.StockItem;
import com.microinvent.inventory.domain.StockMovement;
import com.microinvent.inventory.domain.Stocktake;
import com.microinvent.inventory.domain.Warehouse;
import com.microinvent.inventory.repository.StockBalanceRepository;
import com.microinvent.inventory.repository.StockItemRepository;
import com.microinvent.inventory.repository.StockMovementRepository;
import com.microinvent.inventory.repository.WarehouseRepository;
import com.microinvent.inventory.service.HoldService;
import com.microinvent.inventory.service.InternalStockService;
import com.microinvent.inventory.service.StocktakeService;
import com.microinvent.inventory.service.WarehouseService;
import com.microinvent.inventory.web.dto.HoldRequest;
import com.microinvent.inventory.web.dto.StockCommitRequest;
import com.microinvent.inventory.web.dto.StockReceiveRequest;
import com.microinvent.inventory.web.dto.StockReserveRequest;
import com.microinvent.inventory.web.dto.StocktakeItemsRequest;
import com.microinvent.inventory.web.dto.StocktakeRequest;
import com.microinvent.inventory.web.dto.StocktakeView;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Kiểm kê trên MySQL thật (Testcontainers): luồng lập → đếm → gửi duyệt → duyệt (điều chỉnh tồn, serial mất / tìm lại),
 * khóa giao dịch kho, hủy, lỗi 400 / 403 / 404 / 409, và đồng thời giữa lập phiếu khóa kho với nhập hàng.
 * Catalog-service được giả lập (MockitoBean). Máy không có Docker thì cả lớp được bỏ qua.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class StocktakeIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4").withUsername("root").withPassword("test");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("microinvent.tenant.url-template", () -> "jdbc:mysql://" + MYSQL.getHost() + ":"
                + MYSQL.getMappedPort(3306) + "/inventory_%s?createDatabaseIfNotExist=true");
        r.add("microinvent.tenant.username", () -> "root");
        r.add("microinvent.tenant.password", () -> "test");
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        r.add("microinvent.internal.api-key", () -> "test-internal-key");
        r.add("eureka.client.enabled", () -> "false");
        r.add("microinvent.hold.expiry-initial-delay", () -> "1h");
        r.add("microinvent.outbox.initial-delay", () -> "1h");
    }

    private static final AtomicInteger PRODUCT = new AtomicInteger(7000);
    private static final AtomicInteger REF = new AtomicInteger(1);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UserContext MANAGER = new UserContext(7L, "manager", Set.of("MANAGER"), Set.of(), true, null);

    @MockitoBean
    CatalogClient catalog;
    @MockitoBean
    SettingsClient settings;

    @Autowired
    StocktakeService stocktakes;
    @Autowired
    InternalStockService stock;
    @Autowired
    HoldService holdService;
    @Autowired
    WarehouseService warehouseService;
    @Autowired
    WarehouseRepository warehouses;
    @Autowired
    StockBalanceRepository balances;
    @Autowired
    StockItemRepository items;
    @Autowired
    StockMovementRepository movements;
    @Autowired
    JdbcTemplate jdbc;

    private Integer wh;
    private final Set<Integer> serialProducts = new ConcurrentSkipListSet<>();

    @BeforeEach
    void setUp() {
        wh = warehouse("KK" + REF.getAndIncrement()).getId();
        when(catalog.products(any())).thenAnswer(inv -> products(inv.getArgument(0)));
        when(settings.all()).thenReturn(ApiResponse.ok(Map.of()));
        UserContextHolder.set(MANAGER);
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    // ------------------------------------------------------------------ luồng chính

    @Test
    void lockedStocktakeAdjustsQuantityAndMarksMissingSerialsLost() {
        int plain = PRODUCT.getAndIncrement();
        int serial = serialProduct();
        receive(plain, 10, null, "100");
        receive(serial, 3, serials(serial, 1, 2, 3), "500");

        StocktakeView s = stocktakes.create(new StocktakeRequest(wh, null, true, " Kiểm cuối năm "));
        assertThat(s.code()).matches("PKK-\\d{4}-\\d{4}");
        assertThat(s.status()).isEqualTo(Stocktake.Status.DRAFT);
        assertThat(s.note()).isEqualTo("Kiểm cuối năm");
        assertThat(s.items()).extracting(StocktakeView.Item::productId).containsExactly(plain, serial);
        assertThat(s.items()).extracting(StocktakeView.Item::systemQty).containsExactly(10, 3);
        assertThat(s.items()).extracting(StocktakeView.Item::hasSerial).containsExactly(false, true);
        assertThat(s.items().get(0).productSnapshot()).containsEntry("code", "SP" + plain);
        assertThat(locked(wh)).isTrue();

        // kho khóa: nhập / giữ hàng → 409; kho khác không ảnh hưởng
        assertCode(() -> receive(plain, 1, null, "100"), ErrorCode.CONFLICT);
        assertCode(() -> holdService.create(new HoldRequest(wh, plain, 1, null, null, null, null)),
                ErrorCode.CONFLICT);

        s = stocktakes.updateItems(s.id(), new StocktakeItemsRequest(List.of(
                new StocktakeItemsRequest.Line(plain, 8, null, "vỡ 2"),
                new StocktakeItemsRequest.Line(serial, null, List.of(" S-" + serial + "-1", "S-" + serial + "-2"),
                        null))));
        assertThat(s.status()).isEqualTo(Stocktake.Status.COUNTING);
        assertThat(s.items()).extracting(StocktakeView.Item::diffQty).containsExactly(-2, -1);
        assertThat(s.countedLines()).isEqualTo(2);
        assertThat(s.diffLines()).isEqualTo(2);

        s = stocktakes.submit(s.id());
        assertThat(s.status()).isEqualTo(Stocktake.Status.PENDING_APPROVAL);
        s = stocktakes.approve(s.id());
        assertThat(s.status()).isEqualTo(Stocktake.Status.COMPLETED);
        assertThat(s.approvedBy()).isEqualTo(7);
        assertThat(s.completedAt()).isNotNull();
        assertThat(s.items()).extracting(StocktakeView.Item::adjustedQty).containsExactly(-2, -1);
        assertThat(s.items().get(1).serialsMissing()).containsExactly("S-" + serial + "-3");

        assertThat(bal(plain).getQtyOnHand()).isEqualTo(8);
        assertThat(bal(serial).getQtyOnHand()).isEqualTo(2);
        StockItem lost = item("S-" + serial + "-3");
        assertThat(lost.getStatus()).isEqualTo(StockItem.Status.LOST);
        assertThat(lost.getWarehouseId()).isNull();
        assertThat(lost.getLastWarehouseId()).isEqualTo(wh);
        List<StockMovement> adj = adjustments(s.id());
        assertThat(adj).extracting(StockMovement::getProductId, StockMovement::getQtyChange,
                StockMovement::getQtyBefore, StockMovement::getQtyAfter)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(plain, -2, 10, 8),
                        org.assertj.core.groups.Tuple.tuple(serial, -1, 3, 2));
        assertThat(adj.get(1).getStockItemId()).isEqualTo(lost.getId());
        assertThat(adj.get(1).getUnitCost()).isEqualByComparingTo("500");

        // duyệt xong mở khóa; duyệt / hủy lại → 409
        assertThat(locked(wh)).isFalse();
        receive(plain, 1, null, "100");
        Integer doneId = s.id();
        assertCode(() -> stocktakes.approve(doneId), ErrorCode.CONFLICT);
        assertCode(() -> stocktakes.cancel(doneId), ErrorCode.CONFLICT);
    }

    @Test
    void lostSerialFoundAgainReturnsToStock() {
        int serial = serialProduct();
        receive(serial, 2, serials(serial, 1, 2), "300");
        StocktakeView first = stocktakes.create(new StocktakeRequest(wh, List.of(serial), false, null));
        stocktakes.updateItems(first.id(), counts(serial, null, List.of("S-" + serial + "-1")));
        stocktakes.submit(first.id());
        stocktakes.approve(first.id());
        assertThat(item("S-" + serial + "-2").getStatus()).isEqualTo(StockItem.Status.LOST);

        StocktakeView second = stocktakes.create(new StocktakeRequest(wh, List.of(serial), false, null));
        assertThat(second.items().get(0).systemQty()).isEqualTo(1);
        stocktakes.updateItems(second.id(), counts(serial, 2,
                List.of("S-" + serial + "-1", "S-" + serial + "-2")));
        stocktakes.submit(second.id());
        StocktakeView done = stocktakes.approve(second.id());
        assertThat(done.items().get(0).serialsFound()).containsExactly("S-" + serial + "-2");
        assertThat(done.items().get(0).adjustedQty()).isEqualTo(1);
        StockItem back = item("S-" + serial + "-2");
        assertThat(back.getStatus()).isEqualTo(StockItem.Status.AVAILABLE);
        assertThat(back.getWarehouseId()).isEqualTo(wh);
        assertThat(bal(serial).getQtyOnHand()).isEqualTo(2);
        assertThat(bal(serial).getAvgCost()).isEqualByComparingTo("300");
    }

    /** Review #26 🟠1: phiếu không khóa – phần lệch so với tồn lúc đếm, giao dịch trong lúc kiểm không bị tính 2 lần. */
    @Test
    void unlockedStocktakeComparesWithStockAtCountingTime() {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 10, null, "100");
        StocktakeView s = stocktakes.create(new StocktakeRequest(wh, null, false, null));
        assertThat(locked(wh)).isFalse();
        receive(plain, 5, null, "100"); // không khóa: vẫn nhập được trong lúc kiểm, tồn 15

        StocktakeView counted = stocktakes.updateItems(s.id(), counts(plain, 14, null)); // kệ có 14: thiếu 1
        assertThat(counted.items().get(0).systemQty()).isEqualTo(15);
        assertThat(counted.items().get(0).diffQty()).isEqualTo(-1);
        assertThat(counted.items().get(0).countedAt()).isNotNull();
        receive(plain, 2, null, "100"); // nhập sau lúc đếm, trước lúc duyệt: hệ thống 17
        stocktakes.submit(s.id());
        stocktakes.approve(s.id());
        assertThat(bal(plain).getQtyOnHand()).isEqualTo(16); // 14 trên kệ lúc đếm + 2 nhập sau
    }

    /** Ví dụ trong review: tồn 10, lập phiếu, xuất bán 3, đếm kệ được 7 → tồn sau duyệt 7 (không phải 4). */
    @Test
    void saleDuringUnlockedStocktakeIsNotDeductedTwice() {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 10, null, "100");
        StocktakeView s = stocktakes.create(new StocktakeRequest(wh, null, false, null));
        int slip = REF.getAndIncrement();
        stock.reserve(new StockReserveRequest(wh, StockHold.RefType.EXPORT_SLIP, slip, 1, null, null,
                List.of(new StockReserveRequest.Line(plain, 3, null))));
        stock.commit(new StockCommitRequest(StockHold.RefType.EXPORT_SLIP, slip, 1, StockMovement.Type.EXPORT));
        stocktakes.updateItems(s.id(), counts(plain, 7, null));
        stocktakes.submit(s.id());
        StocktakeView done = stocktakes.approve(s.id());
        assertThat(done.items().get(0).adjustedQty()).isZero();
        assertThat(bal(plain).getQtyOnHand()).isEqualTo(7);
        assertThat(adjustments(s.id())).isEmpty();
    }

    /**
     * Review #26 🟠1, hàng serial: serial nhập sau lúc quét không bị ghi LOST; serial đã quét rồi xuất đi trước lúc duyệt
     * không bị đụng; chỉ serial ở kho lúc quét mà không quét thấy mới LOST.
     */
    @Test
    void unlockedSerialStocktakeOnlyLosesSerialsPresentAtScanTime() {
        int serial = serialProduct();
        receive(serial, 3, serials(serial, 1, 2, 3), "200");
        StocktakeView s = stocktakes.create(new StocktakeRequest(wh, List.of(serial), false, null));
        // quét được 1, 2; số 3 không thấy
        stocktakes.updateItems(s.id(), counts(serial, null, List.of("S-" + serial + "-1", "S-" + serial + "-2")));
        receive(serial, 1, serials(serial, 4), "200"); // nhập sau lúc quét
        int slip = REF.getAndIncrement(); // bán số 1 sau lúc quét
        stock.reserve(new StockReserveRequest(wh, StockHold.RefType.EXPORT_SLIP, slip, 1, null, null,
                List.of(new StockReserveRequest.Line(serial, 1, List.of("S-" + serial + "-1")))));
        stock.commit(new StockCommitRequest(StockHold.RefType.EXPORT_SLIP, slip, 1, StockMovement.Type.EXPORT));
        stocktakes.submit(s.id());
        StocktakeView done = stocktakes.approve(s.id());

        assertThat(done.items().get(0).serialsMissing()).containsExactly("S-" + serial + "-3");
        assertThat(done.items().get(0).serialsFound()).isEmpty();
        assertThat(item("S-" + serial + "-3").getStatus()).isEqualTo(StockItem.Status.LOST);
        assertThat(item("S-" + serial + "-4").getStatus()).isEqualTo(StockItem.Status.AVAILABLE);
        assertThat(item("S-" + serial + "-1").getStatus()).isEqualTo(StockItem.Status.SOLD);
        assertThat(bal(serial).getQtyOnHand()).isEqualTo(2); // số 2 và số 4
    }

    /** Review #26 🟢: nhật ký 1 dòng / serial, event stocktake.completed + audit.log, màn kho hiện mã phiếu đang mở. */
    @Test
    void approveWritesOneMovementPerSerialAndEvents() {
        int serial = serialProduct();
        receive(serial, 3, serials(serial, 1, 2, 3), "200");
        StocktakeView s = stocktakes.create(new StocktakeRequest(wh, null, true, null));
        assertThat(warehouseService.detail(wh).openStocktakeCode()).isEqualTo(s.code());
        assertThat(warehouseService.detail(wh).isStocktakeLocked()).isTrue();
        stocktakes.updateItems(s.id(), counts(serial, null, List.of("S-" + serial + "-1")));
        stocktakes.submit(s.id());
        stocktakes.approve(s.id());

        List<StockMovement> adj = adjustments(s.id());
        assertThat(adj).hasSize(2).allMatch(m -> m.getQtyChange() == -1 && m.getStockItemId() != null);
        assertThat(adj).extracting(StockMovement::getStockItemId).containsExactlyInAnyOrder(
                item("S-" + serial + "-2").getId(), item("S-" + serial + "-3").getId());
        assertThat(adj).extracting(StockMovement::getQtyAfter).containsExactly(2, 1);

        // Nhật ký thao tác: mỗi bước lập / đếm / gửi duyệt / duyệt 1 dòng audit.log
        assertThat(jdbc.queryForList("""
                SELECT JSON_UNQUOTE(JSON_EXTRACT(payload, '$.action')) FROM outbox_events
                WHERE aggregate_type = 'STOCKTAKE' AND aggregate_id = ? AND event_type = 'audit.log' ORDER BY id""",
                String.class, s.id())).containsExactly("CREATE", "COUNT", "SUBMIT", "APPROVE");
        List<Map<String, Object>> events = jdbc.queryForList("""
                SELECT event_type, aggregate_type, payload FROM outbox_events
                WHERE aggregate_type = 'STOCKTAKE' AND aggregate_id = ?
                  AND (event_type <> 'audit.log' OR JSON_EXTRACT(payload, '$.action') = 'APPROVE') ORDER BY id""",
                s.id());
        assertThat(events).extracting(e -> e.get("event_type")).containsExactly("stocktake.completed", "audit.log");
        assertThat(String.valueOf(events.get(0).get("payload"))).contains("\"diffLines\": 1")
                .contains("\"totalDiffValue\": -400");
        assertThat(String.valueOf(events.get(1).get("payload"))).contains("\"action\": \"APPROVE\"")
                .contains("\"entity\": \"STOCKTAKE\"");
        assertThat(warehouseService.detail(wh).openStocktakeCode()).isNull();
    }

    @Test
    void explicitProductWithoutStockCanBeCountedUp() {
        int plain = PRODUCT.getAndIncrement();
        StocktakeView s = stocktakes.create(new StocktakeRequest(wh, List.of(plain), false, null));
        assertThat(s.items().get(0).systemQty()).isZero();
        stocktakes.updateItems(s.id(), counts(plain, 3, null));
        stocktakes.submit(s.id());
        stocktakes.approve(s.id());
        assertThat(bal(plain).getQtyOnHand()).isEqualTo(3);
    }

    @Test
    void surplusInWarehouseWithoutCostUsesCostElsewhereThenCatalogPrice() {
        int stockedElsewhere = PRODUCT.getAndIncrement();
        int neverImported = PRODUCT.getAndIncrement();
        Integer other = warehouse("KK" + REF.getAndIncrement()).getId();
        stock.receive(new StockReceiveRequest(other, StockMovement.RefType.RECEIPT, REF.getAndIncrement(), 1,
                List.of(new StockReceiveRequest.Line(stockedElsewhere, 10, null, new BigDecimal("120"), null, null))));

        StocktakeView s = stocktakes.create(new StocktakeRequest(wh, List.of(stockedElsewhere, neverImported), false,
                null));
        stocktakes.updateItems(s.id(), new StocktakeItemsRequest(List.of(
                new StocktakeItemsRequest.Line(stockedElsewhere, 2, null, null),
                new StocktakeItemsRequest.Line(neverImported, 3, null, null))));
        stocktakes.submit(s.id());
        stocktakes.approve(s.id());

        // kho khác có giá vốn 120 → dùng 120; chưa kho nào có → giá nhập mặc định catalog 50
        assertThat(bal(stockedElsewhere).getAvgCost()).isEqualByComparingTo("120");
        assertThat(bal(neverImported).getAvgCost()).isEqualByComparingTo("50");
        assertThat(adjustments(s.id())).extracting(StockMovement::getUnitCost)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("120"), new BigDecimal("50"));
        // lần nhập sau tính bình quân với giá vừa ghi, không bị kéo về 0: (2×120 + 10×100) / 12
        receive(stockedElsewhere, 10, null, "100");
        assertThat(bal(stockedElsewhere).getAvgCost()).isEqualByComparingTo("103.33");
    }

    @Test
    void cancelUnlocksWarehouseWithoutChangingStock() {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 4, null, "100");
        StocktakeView s = stocktakes.create(new StocktakeRequest(wh, null, true, null));
        stocktakes.updateItems(s.id(), counts(plain, 1, null));
        StocktakeView cancelled = stocktakes.cancel(s.id());
        assertThat(cancelled.status()).isEqualTo(Stocktake.Status.CANCELLED);
        assertThat(locked(wh)).isFalse();
        assertThat(bal(plain).getQtyOnHand()).isEqualTo(4);
        assertThat(adjustments(s.id())).isEmpty();
        assertCode(() -> stocktakes.submit(s.id()), ErrorCode.CONFLICT);
        // hủy xong lập được phiếu mới
        assertThat(stocktakes.create(new StocktakeRequest(wh, null, false, null)).status())
                .isEqualTo(Stocktake.Status.DRAFT);
    }

    @Test
    void savingWarehouseEntityDoesNotClearStocktakeLock() {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 1, null, "100");
        Warehouse before = warehouses.findById(wh).orElseThrow(); // đọc khi chưa khóa
        stocktakes.create(new StocktakeRequest(wh, null, true, null));
        before.setName("Đổi tên trong lúc kiểm kê");
        warehouses.save(before);
        assertThat(locked(wh)).isTrue();
    }

    // ------------------------------------------------------------------ lỗi client / trạng thái

    @Test
    void rejectsInvalidRequestsWith4xx() {
        int plain = PRODUCT.getAndIncrement();
        int serial = serialProduct();
        int other = PRODUCT.getAndIncrement();
        receive(plain, 5, null, "100");
        receive(serial, 1, serials(serial, 1), "100");

        assertCode(() -> stocktakes.create(new StocktakeRequest(wh, List.of(999_999), false, null)),
                ErrorCode.VALIDATION_ERROR);
        Integer empty = warehouse("KKE" + REF.getAndIncrement()).getId();
        assertCode(() -> stocktakes.create(new StocktakeRequest(empty, null, false, null)), ErrorCode.CONFLICT);
        assertCode(() -> stocktakes.create(new StocktakeRequest(123_456, null, false, null)), ErrorCode.NOT_FOUND);

        StocktakeView s = stocktakes.create(new StocktakeRequest(wh, null, false, null));
        // mỗi kho 1 phiếu đang mở
        assertCode(() -> stocktakes.create(new StocktakeRequest(wh, null, false, null)), ErrorCode.CONFLICT);

        assertCode(() -> stocktakes.updateItems(s.id(), counts(other, 1, null)), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> stocktakes.updateItems(s.id(), counts(plain, null, null)), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> stocktakes.updateItems(s.id(), counts(plain, 1, List.of("X"))), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> stocktakes.updateItems(s.id(), counts(serial, 1, null)), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> stocktakes.updateItems(s.id(), counts(serial, 2, List.of("S-" + serial + "-1"))),
                ErrorCode.VALIDATION_ERROR);
        assertCode(() -> stocktakes.updateItems(s.id(), counts(serial, null, List.of("KHONG-CO"))),
                ErrorCode.VALIDATION_ERROR);
        assertCode(() -> stocktakes.updateItems(s.id(), counts(serial, null,
                List.of("S-" + serial + "-1", "S-" + serial + "-1"))), ErrorCode.VALIDATION_ERROR);
        // serial ở kho khác
        Integer elsewhere = warehouse("KKX" + REF.getAndIncrement()).getId();
        stock.receive(new StockReceiveRequest(elsewhere, StockMovement.RefType.RECEIPT, REF.getAndIncrement(), 1,
                List.of(new StockReceiveRequest.Line(serial, 1, List.of("S-" + serial + "-9"), BigDecimal.TEN, null,
                        null))));
        assertCode(() -> stocktakes.updateItems(s.id(), counts(serial, null, List.of("S-" + serial + "-9"))),
                ErrorCode.VALIDATION_ERROR);

        // chưa đếm hết → không gửi duyệt; chưa gửi duyệt → không duyệt
        stocktakes.updateItems(s.id(), counts(plain, 5, null));
        assertCode(() -> stocktakes.submit(s.id()), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> stocktakes.approve(s.id()), ErrorCode.CONFLICT);
        assertCode(() -> stocktakes.get(987_654), ErrorCode.NOT_FOUND);

        // user không có quyền kho
        UserContextHolder.set(new UserContext(8L, "sk", Set.of("STOREKEEPER"), Set.of(-5L), false, null));
        assertCode(() -> stocktakes.get(s.id()), ErrorCode.WAREHOUSE_FORBIDDEN);
        assertCode(() -> stocktakes.updateItems(s.id(), counts(plain, 5, null)), ErrorCode.WAREHOUSE_FORBIDDEN);
        assertCode(() -> stocktakes.create(new StocktakeRequest(wh, null, false, null)),
                ErrorCode.WAREHOUSE_FORBIDDEN);
        assertCode(() -> stocktakes.list(wh, null, PageRequest.of(0, 20)), ErrorCode.WAREHOUSE_FORBIDDEN);
        assertThat(stocktakes.list(null, null, PageRequest.of(0, 20)).content()).isEmpty();
    }

    @Test
    void approveRefusesToDropBelowHeldStock() {
        int plain = PRODUCT.getAndIncrement();
        int serial = serialProduct();
        receive(plain, 5, null, "100");
        receive(serial, 1, serials(serial, 1), "100");
        StocktakeView s = stocktakes.create(new StocktakeRequest(wh, null, false, null));
        stock.reserve(new StockReserveRequest(wh, StockHold.RefType.EXPORT_SLIP, REF.getAndIncrement(), 1, null,
                null, List.of(new StockReserveRequest.Line(plain, 4, null),
                        new StockReserveRequest.Line(serial, 1, List.of("S-" + serial + "-1")))));
        stocktakes.updateItems(s.id(), new StocktakeItemsRequest(List.of(
                new StocktakeItemsRequest.Line(plain, 5, null, null),
                new StocktakeItemsRequest.Line(serial, null, List.of(), null))));
        stocktakes.submit(s.id());
        // serial đang giữ cho phiếu xuất mà không quét thấy
        assertCode(() -> stocktakes.approve(s.id()), ErrorCode.CONFLICT);

        stocktakes.cancel(s.id());
        StocktakeView again = stocktakes.create(new StocktakeRequest(wh, List.of(plain), false, null));
        stocktakes.updateItems(again.id(), counts(plain, 2, null));
        stocktakes.submit(again.id());
        assertCode(() -> stocktakes.approve(again.id()), ErrorCode.CONFLICT); // 2 < 4 đang giữ
        assertThat(bal(plain).getQtyOnHand()).isEqualTo(5);
    }

    // ------------------------------------------------------------------ đồng thời

    /**
     * Lập phiếu khóa kho cùng lúc với nhiều lần nhập hàng: lần nhập nào thành công thì đã nằm trong số chụp, lần nào
     * đến sau thì bị chặn (409) – không có lần nhập nào lọt vào sau khi chụp.
     */
    @Test
    void lockingStocktakeRacingWithReceiptsNeverMissesAReceipt() throws Exception {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 1, null, "100");
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int k = 0; k < 6; k++) {
            tasks.add(() -> {
                receive(plain, 1, null, "100");
                return "ok";
            });
        }
        tasks.add(() -> stocktakes.create(new StocktakeRequest(wh, List.of(plain), true, null)));
        List<Object> results = runConcurrently(tasks);

        StocktakeView s = results.stream().filter(StocktakeView.class::isInstance).map(StocktakeView.class::cast)
                .findFirst().orElseThrow(() -> new AssertionError("Lập phiếu lỗi: " + results));
        long ok = results.stream().filter("ok"::equals).count();
        results.stream().filter(BusinessException.class::isInstance)
                .forEach(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(results.stream().filter(r -> r instanceof Exception && !(r instanceof BusinessException)))
                .isEmpty();
        assertThat(bal(plain).getQtyOnHand()).isEqualTo(1 + ok);
        assertThat(s.items().get(0).systemQty()).isEqualTo(bal(plain).getQtyOnHand());
    }

    // ------------------------------------------------------------------ tiện ích

    private int serialProduct() {
        int p = PRODUCT.getAndIncrement();
        serialProducts.add(p);
        return p;
    }

    private static List<String> serials(int product, int... nos) {
        List<String> list = new ArrayList<>();
        for (int n : nos) {
            list.add("S-" + product + "-" + n);
        }
        return list;
    }

    private static StocktakeItemsRequest counts(int product, Integer qty, List<String> serials) {
        return new StocktakeItemsRequest(List.of(new StocktakeItemsRequest.Line(product, qty, serials, null)));
    }

    private JsonNode products(CatalogClient.ProductIds req) {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode list = root.putObject("data").putArray("products");
        for (Integer id : req.ids()) {
            if (id >= 900000) {
                continue;
            }
            list.addObject().put("id", id).put("code", "SP" + id).put("name", "Sản phẩm " + id).put("unit", "cái")
                    .put("hasSerial", serialProducts.contains(id)).put("defaultPriceIn", new BigDecimal("50.00"))
                    .put("deleted", false);
        }
        return root;
    }

    private void receive(int product, int qty, List<String> serials, String cost) {
        stock.receive(new StockReceiveRequest(wh, StockMovement.RefType.RECEIPT, REF.getAndIncrement(), 1,
                List.of(new StockReceiveRequest.Line(product, qty, serials, new BigDecimal(cost), null, null))));
    }

    private Warehouse warehouse(String code) {
        Warehouse w = new Warehouse();
        w.setCode(code);
        w.setName("Kho " + code);
        w.setType(Warehouse.Type.BRANCH);
        w.setAddress("Test");
        w.setStatus(Warehouse.Status.ACTIVE);
        return warehouses.save(w);
    }

    private boolean locked(Integer warehouseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT is_stocktake_locked FROM warehouses WHERE id = ?",
                Boolean.class, warehouseId));
    }

    private StockBalance bal(int product) {
        return balances.findByProductIdAndWarehouseId(product, wh).orElseThrow();
    }

    private StockItem item(String serial) {
        return items.findBySerial(serial).orElseThrow();
    }

    private List<StockMovement> adjustments(Integer stocktakeId) {
        return movements.findAll().stream().filter(m -> m.getRefType() == StockMovement.RefType.STOCKTAKE
                && m.getRefId().equals(stocktakeId)).sorted((a, b) -> Long.compare(a.getId(), b.getId())).toList();
    }

    private static void assertCode(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(code);
    }

    private static List<Object> runConcurrently(List<Callable<Object>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        for (Callable<Object> c : tasks) {
            futures.add(pool.submit(() -> {
                UserContextHolder.set(MANAGER);
                start.await();
                try {
                    return c.call();
                } catch (Exception ex) {
                    return ex;
                } finally {
                    UserContextHolder.clear();
                }
            }));
        }
        start.countDown();
        List<Object> results = new ArrayList<>();
        for (Future<Object> f : futures) {
            results.add(f.get());
        }
        pool.shutdown();
        return results;
    }
}
