package com.microinvent.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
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
import com.microinvent.inventory.domain.StockTransfer;
import com.microinvent.inventory.domain.TransferDiscrepancy;
import com.microinvent.inventory.domain.Warehouse;
import com.microinvent.inventory.repository.StockBalanceRepository;
import com.microinvent.inventory.repository.StockHoldRepository;
import com.microinvent.inventory.repository.StockItemRepository;
import com.microinvent.inventory.repository.StockMovementRepository;
import com.microinvent.inventory.repository.WarehouseRepository;
import com.microinvent.inventory.service.InternalStockService;
import com.microinvent.inventory.service.TransferOverdueSettings;
import com.microinvent.inventory.service.TransferPdfService;
import com.microinvent.inventory.service.TransferService;
import com.microinvent.inventory.web.dto.StockReceiveRequest;
import com.microinvent.inventory.web.dto.TransferReceiveRequest;
import com.microinvent.inventory.web.dto.TransferRejectRequest;
import com.microinvent.inventory.web.dto.TransferRequest;
import com.microinvent.inventory.web.dto.TransferResolveRequest;
import com.microinvent.inventory.web.dto.TransferShipRequest;
import com.microinvent.inventory.web.dto.TransferView;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Chuyển kho trên MySQL thật (Testcontainers): luồng 8 trạng thái, tồn / serial / nhật ký ở 2 kho, sai lệch và 3 cách
 * xử lý, kịch bản 8.5#3 (xuất trừ tồn nguồn), #4 (nhận thiếu → sai lệch), #9 (hủy trước khi xuất), đồng thời.
 * Catalog-service được giả lập (MockitoBean). Máy không có Docker thì cả lớp được bỏ qua.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class TransferIntegrationTest {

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
        // Không có RabbitMQ: giữ event trong outbox_events để kiểm, relay không chạy.
        r.add("microinvent.outbox.initial-delay", () -> "1h");
    }

    private static final AtomicInteger PRODUCT = new AtomicInteger(5000);
    private static final AtomicInteger REF = new AtomicInteger(1);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UserContext MANAGER = new UserContext(7L, "manager", Set.of("MANAGER"), Set.of(), true, null);

    @MockitoBean
    CatalogClient catalog;
    @MockitoBean
    SettingsClient settings;
    @MockitoSpyBean
    TransferOverdueSettings overdueSettings;
    /** Có lần đọc TRANSFER_OVERDUE_DAYS (có thể gọi identity) nào chạy trong transaction không. */
    private final AtomicBoolean daysReadInTransaction = new AtomicBoolean();

    @Autowired
    TransferService transfers;
    @Autowired
    TransferPdfService pdf;
    @Autowired
    InternalStockService stock;
    @Autowired
    WarehouseRepository warehouses;
    @Autowired
    StockBalanceRepository balances;
    @Autowired
    StockItemRepository items;
    @Autowired
    StockHoldRepository holds;
    @Autowired
    StockMovementRepository movements;
    @Autowired
    JdbcTemplate jdbc;

    private Integer src;
    private Integer dst;
    private final Set<Integer> serialProducts = new java.util.concurrent.ConcurrentSkipListSet<>();

    @BeforeEach
    void setUp() {
        src = warehouse("TS" + REF.getAndIncrement()).getId();
        dst = warehouse("TD" + REF.getAndIncrement()).getId();
        when(catalog.products(any())).thenAnswer(inv -> products(inv.getArgument(0)));
        // khác mặc định 3 của application.yml để thấy giá trị đọc từ identity được dùng
        when(settings.all()).thenReturn(ApiResponse.ok(Map.of("TRANSFER_OVERDUE_DAYS", "5")));
        doAnswer(inv -> {
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                daysReadInTransaction.set(true);
            }
            return inv.callRealMethod();
        }).when(overdueSettings).days();
        UserContextHolder.set(MANAGER);
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    // ------------------------------------------------------------------ luồng chính

    @Test
    void fullFlowWithDiscrepanciesResolvedThreeWays() {
        int plain = PRODUCT.getAndIncrement();
        int serial = serialProduct();
        receive(plain, 10, null, "100");
        receive(serial, 2, List.of("S-" + serial + "-1", "S-" + serial + "-2"), "500");

        TransferView t = transfers.create(request(List.of(line(plain, 5, null),
                line(serial, 2, List.of("S-" + serial + "-1", "S-" + serial + "-2")))));
        assertThat(t.status()).isEqualTo(StockTransfer.Status.DRAFT);
        assertThat(t.code()).matches("PCK-\\d{4}-\\d{4}");

        t = transfers.submit(t.id());
        assertThat(t.status()).isEqualTo(StockTransfer.Status.PENDING);
        assertThat(t.totalValue()).isEqualByComparingTo("1500"); // 5 × 100 + 2 × 500
        assertThat(bal(plain, src).getQtyHold()).isEqualTo(5);
        assertThat(item("S-" + serial + "-1").getStatus()).isEqualTo(StockItem.Status.HOLD);

        t = transfers.approve(t.id());
        assertThat(t.approvedBy()).isEqualTo(7);

        // 8.5#3: xuất → trừ tồn kho nguồn, cộng "đang chuyển đến" kho đích
        t = transfers.ship(t.id(), new TransferShipRequest(StockTransfer.ShippingMethod.CARRIER, "VD123",
                new BigDecimal("30000"), null));
        assertThat(t.status()).isEqualTo(StockTransfer.Status.IN_TRANSIT);
        assertThat(onHandHoldTransit(plain, src)).containsExactly(5, 0, 0);
        assertThat(onHandHoldTransit(plain, dst)).containsExactly(0, 0, 5);
        assertThat(onHandHoldTransit(serial, dst)).containsExactly(0, 0, 2);
        StockItem u1 = item("S-" + serial + "-1");
        assertThat(u1.getStatus()).isEqualTo(StockItem.Status.IN_TRANSIT);
        assertThat(u1.getWarehouseId()).isNull();
        assertThat(holds.findByRefTypeAndRefIdAndStatus(StockHold.RefType.TRANSFER, t.id(), StockHold.Status.ACTIVE))
                .isEmpty();

        // 8.5#4: nhận 3/5 (1 hỏng) hàng thường, 1/2 serial
        Long plainItem = itemId(t, plain);
        Long serialItem = itemId(t, serial);
        t = transfers.receive(t.id(), new TransferReceiveRequest(List.of(
                new TransferReceiveRequest.Item(plainItem, 3, 1, null, null, "1 thùng móp"),
                new TransferReceiveRequest.Item(serialItem, 1, 0, List.of("S-" + serial + "-1"), null, null))));
        assertThat(t.status()).isEqualTo(StockTransfer.Status.DISCREPANCY);
        assertThat(t.discrepancies()).extracting(TransferView.Discrepancy::diffType, TransferView.Discrepancy::qtyDiff)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(TransferDiscrepancy.Type.MISSING, -2),
                        org.assertj.core.groups.Tuple.tuple(TransferDiscrepancy.Type.DAMAGED, -1),
                        org.assertj.core.groups.Tuple.tuple(TransferDiscrepancy.Type.MISSING, -1));
        assertThat(onHandHoldTransit(plain, dst)).containsExactly(3, 0, 2);
        assertThat(bal(plain, dst).getQtyDamaged()).isEqualTo(1);
        assertThat(bal(plain, dst).getAvgCost()).isEqualByComparingTo("100");
        assertThat(item("S-" + serial + "-1").getWarehouseId()).isEqualTo(dst);
        assertThat(item("S-" + serial + "-2").getStatus()).isEqualTo(StockItem.Status.IN_TRANSIT);

        Integer id = t.id();
        assertThatThrownBy(() -> transfers.complete(id)).isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(ErrorCode.CONFLICT);

        // Thiếu hàng thường → hoàn về kho nguồn; hỏng → ghi nhận tại kho đích; thiếu serial → giao bổ sung
        t = transfers.resolve(id, discrepancy(t, plainItem, TransferDiscrepancy.Type.MISSING),
                new TransferResolveRequest(TransferDiscrepancy.Resolution.RETURN_TO_SOURCE, "Hàng chưa lên xe"));
        assertThat(onHandHoldTransit(plain, src)).containsExactly(7, 0, 0);
        assertThat(onHandHoldTransit(plain, dst)).containsExactly(3, 0, 0);
        t = transfers.resolve(id, discrepancy(t, plainItem, TransferDiscrepancy.Type.DAMAGED),
                new TransferResolveRequest(TransferDiscrepancy.Resolution.LOSS, null));
        t = transfers.resolve(id, discrepancy(t, serialItem, TransferDiscrepancy.Type.MISSING),
                new TransferResolveRequest(TransferDiscrepancy.Resolution.RESEND, "Đi chuyến sau"));
        assertThat(onHandHoldTransit(serial, dst)).containsExactly(2, 0, 0);
        assertThat(item("S-" + serial + "-2").getStatus()).isEqualTo(StockItem.Status.AVAILABLE);
        assertThat(item("S-" + serial + "-2").getWarehouseId()).isEqualTo(dst);

        t = transfers.complete(id);
        assertThat(t.status()).isEqualTo(StockTransfer.Status.COMPLETED);

        // Tổng hệ thống bảo toàn: hàng thường 10 = 7 nguồn + 3 đích; serial 2 ở kho đích
        assertThat(bal(plain, src).getQtyOnHand() + bal(plain, dst).getQtyOnHand()).isEqualTo(10);
        assertThat(movements.findByProductIdAndRefTypeAndRefIdOrderById(plain, StockMovement.RefType.TRANSFER, id))
                .extracting(StockMovement::getMovementType, StockMovement::getWarehouseId, StockMovement::getQtyChange)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(StockMovement.Type.TRANSFER_OUT, src, -5),
                        org.assertj.core.groups.Tuple.tuple(StockMovement.Type.TRANSFER_IN, dst, 3),
                        org.assertj.core.groups.Tuple.tuple(StockMovement.Type.TRANSFER_IN, src, 2));
        assertThat(jdbc.queryForList("SELECT event_type FROM outbox_events WHERE aggregate_id = ?"
                + " AND event_type <> 'audit.log' ORDER BY id", String.class, id)).containsExactly("transfer.submitted",
                "transfer.shipped", "transfer.received", "transfer.discrepancy");
        assertThat(jdbc.queryForList("""
                SELECT JSON_UNQUOTE(JSON_EXTRACT(payload, '$.action')) FROM outbox_events
                WHERE aggregate_type = 'TRANSFER' AND aggregate_id = ? AND event_type = 'audit.log' ORDER BY id""",
                String.class, id)).startsWith("CREATE", "SUBMIT").contains("SHIP", "RECEIVE", "RESOLVE_DISCREPANCY");
        assertThat(pdf.render(id).content()).startsWith("%PDF".getBytes());
    }

    @Test
    void damagedReturnedToSourceAndMissingSerialLost() {
        int serial = serialProduct();
        List<String> sn = List.of("D-" + serial + "-1", "D-" + serial + "-2", "D-" + serial + "-3");
        receive(serial, 3, sn, "200");
        TransferView t = shipped(List.of(line(serial, 3, sn)));
        Long it = itemId(t, serial);

        t = transfers.receive(t.id(), new TransferReceiveRequest(List.of(
                new TransferReceiveRequest.Item(it, 2, null, sn.subList(0, 2), List.of(sn.get(1)), null))));
        assertThat(item(sn.get(1)).getStatus()).isEqualTo(StockItem.Status.DAMAGED);
        assertThat(bal(serial, dst).getQtyDamaged()).isEqualTo(1);

        t = transfers.resolve(t.id(), discrepancy(t, it, TransferDiscrepancy.Type.DAMAGED),
                new TransferResolveRequest(TransferDiscrepancy.Resolution.RETURN_TO_SOURCE, null));
        assertThat(item(sn.get(1)).getWarehouseId()).isEqualTo(src);
        assertThat(bal(serial, src).getQtyDamaged()).isEqualTo(1);
        assertThat(onHandHoldTransit(serial, dst)).containsExactly(1, 0, 1);

        t = transfers.resolve(t.id(), discrepancy(t, it, TransferDiscrepancy.Type.MISSING),
                new TransferResolveRequest(TransferDiscrepancy.Resolution.LOSS, "Mất trên đường"));
        assertThat(item(sn.get(2)).getStatus()).isEqualTo(StockItem.Status.LOST);
        assertThat(onHandHoldTransit(serial, dst)).containsExactly(1, 0, 0);
        // hàng mất phải để lại dấu vết ở nhật ký tồn kho đích (báo cáo nạp từ stock_movements)
        StockMovement loss = movements.findByProductIdAndRefTypeAndRefIdOrderById(serial,
                StockMovement.RefType.TRANSFER, t.id()).getLast();
        assertThat(loss.getMovementType()).isEqualTo(StockMovement.Type.DAMAGED);
        assertThat(loss.getWarehouseId()).isEqualTo(dst);
        assertThat(List.of(loss.getQtyChange(), loss.getQtyBefore(), loss.getQtyAfter())).containsExactly(-1, 1, 0);
        assertThat(loss.getUnitCost()).isEqualByComparingTo("200");
        assertThat(loss.getStockItemId()).isEqualTo(item(sn.get(2)).getId());
        assertThat(transfers.complete(t.id()).status()).isEqualTo(StockTransfer.Status.COMPLETED);
    }

    @Test
    void excessOnlyRecordedAndReturnedToSource() {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 4, null, "10");
        TransferView t = shipped(List.of(line(plain, 4, null)));
        t = transfers.receive(t.id(), new TransferReceiveRequest(List.of(
                new TransferReceiveRequest.Item(itemId(t, plain), 5, 0, null, null, null))));
        assertThat(t.discrepancies()).singleElement().satisfies(d -> {
            assertThat(d.diffType()).isEqualTo(TransferDiscrepancy.Type.EXCESS);
            assertThat(d.qtyDiff()).isEqualTo(1);
        });
        assertThat(onHandHoldTransit(plain, dst)).containsExactly(4, 0, 0); // hàng thừa không vào tồn
        Integer id = t.id();
        Integer dId = t.discrepancies().get(0).id();
        assertCode(() -> transfers.resolve(id, dId, new TransferResolveRequest(TransferDiscrepancy.Resolution.LOSS,
                null)), ErrorCode.VALIDATION_ERROR);
        transfers.resolve(id, dId, new TransferResolveRequest(TransferDiscrepancy.Resolution.RETURN_TO_SOURCE, null));
        assertThat(transfers.complete(id).status()).isEqualTo(StockTransfer.Status.COMPLETED);
    }

    @Test
    void receiveAllAsSentGoesToReceivedThenCompleted() {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 2, null, "50");
        TransferView t = shipped(List.of(line(plain, 2, null)));
        t = transfers.receive(t.id(), new TransferReceiveRequest(List.of(
                new TransferReceiveRequest.Item(itemId(t, plain), 2, 0, null, null, null))));
        assertThat(t.status()).isEqualTo(StockTransfer.Status.RECEIVED);
        assertThat(t.discrepancies()).isEmpty();
        assertThat(transfers.complete(t.id()).status()).isEqualTo(StockTransfer.Status.COMPLETED);
    }

    // ------------------------------------------------------------------ từ chối / hủy / ngưỡng

    @Test
    void rejectReleasesHoldsAndCancelOnlyBeforeShip() {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 3, null, "10");
        TransferView t = transfers.submit(transfers.create(request(List.of(line(plain, 3, null)))).id());
        assertThat(bal(plain, src).available()).isZero();

        t = transfers.reject(t.id(), new TransferRejectRequest("Sai kho đích"));
        assertThat(t.status()).isEqualTo(StockTransfer.Status.DRAFT);
        assertThat(t.rejectReason()).isEqualTo("Sai kho đích");
        assertThat(bal(plain, src).available()).isEqualTo(3);

        // 8.5#9: hủy trước khi xuất nhả hàng; sau khi xuất thì 409
        t = transfers.submit(t.id());
        t = transfers.cancel(t.id());
        assertThat(t.status()).isEqualTo(StockTransfer.Status.CANCELLED);
        assertThat(bal(plain, src).available()).isEqualTo(3);

        TransferView shipped = shipped(List.of(line(plain, 1, null)));
        assertCode(() -> transfers.cancel(shipped.id()), ErrorCode.CONFLICT);
        assertCode(() -> transfers.update(shipped.id(), request(List.of(line(plain, 1, null)))), ErrorCode.CONFLICT);
    }

    @Test
    void underThresholdIsAutoApproved() {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 2, null, "10");
        Object old = ReflectionTestUtils.getField(transfers, "approvalThreshold");
        ReflectionTestUtils.setField(transfers, "approvalThreshold", new BigDecimal("1000"));
        try {
            TransferView t = transfers.submit(transfers.create(request(List.of(line(plain, 2, null)))).id());
            assertThat(t.status()).isEqualTo(StockTransfer.Status.APPROVED);
            assertThat(t.approvedBy()).isNull();
        } finally {
            ReflectionTestUtils.setField(transfers, "approvalThreshold", old);
        }
    }

    // ------------------------------------------------------------------ lỗi client

    @Test
    void clientErrorsAre4xx() {
        int plain = PRODUCT.getAndIncrement();
        int serial = serialProduct();
        receive(plain, 1, null, "10");
        receive(serial, 1, List.of("E-" + serial), "10");

        assertCode(() -> transfers.create(new TransferRequest(src, src, null, null, null, List.of(line(plain, 1, null)))),
                ErrorCode.VALIDATION_ERROR);
        assertCode(() -> transfers.create(request(List.of(line(serial, 1, null)))), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> transfers.create(request(List.of(line(plain, 1, List.of("X"))))), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> transfers.create(new TransferRequest(src, 999999, null, null, null,
                List.of(line(plain, 1, null)))), ErrorCode.NOT_FOUND);
        assertCode(() -> transfers.get(999999), ErrorCode.NOT_FOUND);

        // không đủ hàng → 409, không giữ gì
        TransferView big = transfers.create(request(List.of(line(plain, 2, null))));
        assertCode(() -> transfers.submit(big.id()), ErrorCode.STOCK_NOT_ENOUGH);
        assertThat(bal(plain, src).getQtyHold()).isZero();

        // duyệt phiếu nháp → 409
        assertCode(() -> transfers.approve(big.id()), ErrorCode.CONFLICT);

        // nhận: serial lạ, thiếu dòng
        TransferView t = shipped(List.of(line(serial, 1, List.of("E-" + serial))));
        Long it = itemId(t, serial);
        assertCode(() -> transfers.receive(t.id(), new TransferReceiveRequest(List.of(
                new TransferReceiveRequest.Item(it, 1, 0, List.of("LA"), null, null)))), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> transfers.receive(t.id(), new TransferReceiveRequest(List.of(
                new TransferReceiveRequest.Item(-1L, 1, 0, null, null, null)))), ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void warehouseAccessIsChecked() {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 2, null, "10");
        TransferView t = shipped(List.of(line(plain, 1, null)));

        UserContext srcKeeper = new UserContext(8L, "kho-nguon", Set.of("STOREKEEPER"), Set.of(src.longValue()), false,
                null);
        UserContext other = new UserContext(9L, "kho-khac", Set.of("STOREKEEPER"), Set.of(), false, null);
        UserContextHolder.set(srcKeeper);
        assertThat(transfers.get(t.id()).id()).isEqualTo(t.id());
        assertCode(() -> transfers.receive(t.id(), new TransferReceiveRequest(List.of(
                new TransferReceiveRequest.Item(itemId(t, plain), 1, 0, null, null, null)))),
                ErrorCode.WAREHOUSE_FORBIDDEN);
        UserContextHolder.set(other);
        assertCode(() -> transfers.get(t.id()), ErrorCode.WAREHOUSE_FORBIDDEN);
        assertCode(() -> transfers.create(request(List.of(line(plain, 1, null)))), ErrorCode.WAREHOUSE_FORBIDDEN);
        assertThat(transfers.list(null, null, null, null, null, null, PageRequest.of(0, 50)).content())
                .noneMatch(v -> v.id().equals(t.id()));
    }

    @Test
    void listFiltersByDirectionAndOverdue() {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 1, null, "10");
        TransferView t = shipped(List.of(line(plain, 1, null)));
        jdbc.update("UPDATE stock_transfers SET shipped_at = NOW() - INTERVAL 10 DAY WHERE id = ?", t.id());

        UserContextHolder.set(new UserContext(7L, "manager", Set.of("MANAGER"), Set.of(), true, dst.longValue()));
        assertThat(transfers.list("in", null, null, true, null, null, PageRequest.of(0, 50)).content())
                .extracting(TransferView::id).contains(t.id());
        assertThat(transfers.list("out", null, null, null, null, null, PageRequest.of(0, 50)).content())
                .extracting(TransferView::id).doesNotContain(t.id());
        assertThat(transfers.get(t.id()).overdue()).isTrue();
        assertCode(() -> transfers.list("sideways", null, null, null, null, null, PageRequest.of(0, 5)),
                ErrorCode.BAD_REQUEST);
    }

    /** Cùng quy tắc với cảnh báo TRANSFER_OVERDUE: ngày dự kiến nếu có, không thì TRANSFER_OVERDUE_DAYS (= 5). */
    @Test
    void overdueUsesExpectedDateElseSettingDays() {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 4, null, "10");
        Integer withinDays = shipped(List.of(line(plain, 1, null))).id();
        Integer pastDays = shipped(List.of(line(plain, 1, null))).id();
        Integer expectedLater = shipped(List.of(line(plain, 1, null))).id();
        Integer expectedPassed = shipped(List.of(line(plain, 1, null))).id();
        jdbc.update("UPDATE stock_transfers SET shipped_at = NOW() - INTERVAL 4 DAY WHERE id = ?", withinDays);
        jdbc.update("UPDATE stock_transfers SET shipped_at = NOW() - INTERVAL 6 DAY WHERE id = ?", pastDays);
        jdbc.update("UPDATE stock_transfers SET shipped_at = NOW() - INTERVAL 10 DAY,"
                + " expected_date = CURDATE() + INTERVAL 2 DAY WHERE id = ?", expectedLater);
        jdbc.update("UPDATE stock_transfers SET expected_date = CURDATE() - INTERVAL 1 DAY WHERE id = ?",
                expectedPassed);

        assertThat(transfers.get(withinDays).overdue()).isFalse();
        assertThat(transfers.get(pastDays).overdue()).isTrue();
        assertThat(transfers.get(expectedLater).overdue()).isFalse();
        assertThat(transfers.get(expectedPassed).overdue()).isTrue();
        List<Integer> mine = List.of(withinDays, pastDays, expectedLater, expectedPassed);
        assertThat(transfers.list(null, null, src, true, null, null, PageRequest.of(0, 50)).content())
                .extracting(TransferView::id).filteredOn(mine::contains)
                .containsExactlyInAnyOrder(pastDays, expectedPassed);
        assertThat(transfers.list(null, null, src, false, null, null, PageRequest.of(0, 50)).content())
                .extracting(TransferView::id).filteredOn(mine::contains)
                .containsExactlyInAnyOrder(withinDays, expectedLater);
        assertThat(transfers.list(null, null, src, null, null, null, PageRequest.of(0, 50)).content())
                .filteredOn(v -> mine.contains(v.id()))
                .allMatch(v -> v.overdue() == (v.id().equals(pastDays) || v.id().equals(expectedPassed)));
    }

    /** Năm ngoài 1000–9999 là lỗi của client (400), không để MySQL báo "Data truncation" (409). */
    @Test
    void expectedDateOutOfRangeIs400() {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 1, null, "10");
        assertCode(() -> transfers.create(new TransferRequest(src, dst, LocalDate.of(99999, 1, 1), null, null,
                List.of(line(plain, 1, null)))), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> transfers.create(new TransferRequest(src, dst, LocalDate.of(999, 1, 1), null, null,
                List.of(line(plain, 1, null)))), ErrorCode.VALIDATION_ERROR);

        Integer id = approved(request(List.of(line(plain, 1, null))));
        assertCode(() -> transfers.ship(id, new TransferShipRequest(null, null, null, LocalDate.of(99999, 1, 1))),
                ErrorCode.VALIDATION_ERROR);
        assertThat(transfers.get(id).status()).isEqualTo(StockTransfer.Status.APPROVED);
        assertThat(bal(plain, src).getQtyOnHand()).isEqualTo(1);
    }

    /** Ngày dự kiến đã qua → phiếu quá hạn ngay khi xuất: chặn từ đầu (400). Hôm nay vẫn được. */
    @Test
    void expectedDateInThePastIs400() {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 1, null, "10");
        LocalDate yesterday = LocalDate.now().minusDays(1);
        assertCode(() -> transfers.create(new TransferRequest(src, dst, yesterday, null, null,
                List.of(line(plain, 1, null)))), ErrorCode.VALIDATION_ERROR);
        Integer id = transfers.create(new TransferRequest(src, dst, LocalDate.now(), null, null,
                List.of(line(plain, 1, null)))).id();
        assertCode(() -> transfers.update(id, new TransferRequest(src, dst, yesterday, null, null,
                List.of(line(plain, 1, null)))), ErrorCode.VALIDATION_ERROR);
        transfers.approve(transfers.submit(id).id());
        assertCode(() -> transfers.ship(id, new TransferShipRequest(null, null, null, yesterday)),
                ErrorCode.VALIDATION_ERROR);
        TransferView shipped = transfers.ship(id, new TransferShipRequest(null, null, null, LocalDate.now()));
        assertThat(shipped.status()).isEqualTo(StockTransfer.Status.IN_TRANSIT);
        assertThat(shipped.overdue()).isFalse();
    }

    /**
     * Xuất kho giữ khóa phiếu / tồn / serial: không được gọi identity. Xem / lọc đọc số ngày trước khi mở transaction
     * (identity chậm không giữ connection DB).
     */
    @Test
    void overdueDaysReadOutsideTransactionAndNeverWhileShipping() {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 2, null, "10");
        Integer id = approved(request(List.of(line(plain, 1, null))));
        Integer late = approved(new TransferRequest(src, dst, LocalDate.now(), null, null,
                List.of(line(plain, 1, null))));
        clearInvocations(overdueSettings);

        assertThat(transfers.ship(id, null).overdue()).isFalse();
        transfers.ship(late, null);
        verify(overdueSettings, never()).days();

        jdbc.update("UPDATE stock_transfers SET expected_date = CURDATE() - INTERVAL 1 DAY WHERE id = ?", late);
        assertThat(transfers.get(late).overdue()).isTrue();
        assertThat(transfers.list(null, null, src, true, null, null, PageRequest.of(0, 50)).content())
                .extracting(TransferView::id).contains(late).doesNotContain(id);
        verify(overdueSettings, times(2)).days();
        assertThat(daysReadInTransaction).isFalse();
    }

    // ------------------------------------------------------------------ đồng thời

    @Test
    void twoTransfersForSameStockOnlyOneSubmitWins() throws Exception {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 5, null, "10");
        Integer a = transfers.create(request(List.of(line(plain, 5, null)))).id();
        Integer b = transfers.create(request(List.of(line(plain, 5, null)))).id();

        List<Object> results = runConcurrently(List.of(() -> transfers.submit(a), () -> transfers.submit(b)));

        assertThat(results).filteredOn(r -> r instanceof TransferView).hasSize(1);
        assertThat(results).filteredOn(r -> r instanceof BusinessException).singleElement()
                .extracting(r -> ((BusinessException) r).getCode()).isEqualTo(ErrorCode.STOCK_NOT_ENOUGH);
        assertThat(bal(plain, src).getQtyHold()).isEqualTo(5);
    }

    @Test
    void shipAndCancelAtTheSameTimeOnlyOneWins() throws Exception {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 3, null, "10");
        TransferView t = transfers.approve(transfers.submit(transfers.create(request(List.of(line(plain, 3, null))))
                .id()).id());

        List<Object> results = runConcurrently(List.of(() -> transfers.ship(t.id(), null),
                () -> transfers.cancel(t.id())));

        assertThat(results).filteredOn(r -> r instanceof TransferView).hasSize(1);
        assertThat(results).filteredOn(r -> r instanceof BusinessException).singleElement()
                .extracting(r -> ((BusinessException) r).getCode()).isEqualTo(ErrorCode.CONFLICT);
        StockBalance s = bal(plain, src);
        TransferView after = transfers.get(t.id());
        if (after.status() == StockTransfer.Status.IN_TRANSIT) {
            assertThat(List.of(s.getQtyOnHand(), s.getQtyHold(), bal(plain, dst).getQtyInTransitIn()))
                    .containsExactly(0, 0, 3);
        } else {
            assertThat(after.status()).isEqualTo(StockTransfer.Status.CANCELLED);
            assertThat(List.of(s.getQtyOnHand(), s.getQtyHold())).containsExactly(3, 0);
        }
    }

    @Test
    void oppositeTransfersOfSameProductDoNotDeadlock() throws Exception {
        int plain = PRODUCT.getAndIncrement();
        receive(plain, 4, null, "10");
        stock.receive(new StockReceiveRequest(dst, StockMovement.RefType.RECEIPT, REF.getAndIncrement(), 1,
                List.of(new StockReceiveRequest.Line(plain, 4, null, new BigDecimal("10"), null, null))));
        Integer ab = approved(request(List.of(line(plain, 4, null))));
        Integer ba = approved(new TransferRequest(dst, src, null, null, null, List.of(line(plain, 4, null))));

        List<Object> results = runConcurrently(List.of(() -> transfers.ship(ab, null), () -> transfers.ship(ba, null)));

        assertThat(results).allMatch(r -> r instanceof TransferView);
        assertThat(List.of(bal(plain, src).getQtyOnHand(), bal(plain, src).getQtyInTransitIn(),
                bal(plain, dst).getQtyOnHand(), bal(plain, dst).getQtyInTransitIn())).containsExactly(0, 4, 0, 4);
    }

    // ------------------------------------------------------------------ tiện ích

    private TransferView shipped(List<TransferRequest.Line> lines) {
        return transfers.ship(approved(request(lines)), null);
    }

    private Integer approved(TransferRequest req) {
        return transfers.approve(transfers.submit(transfers.create(req).id()).id()).id();
    }

    private TransferRequest request(List<TransferRequest.Line> lines) {
        return new TransferRequest(src, dst, null, "Bổ sung hàng", null, lines);
    }

    private static TransferRequest.Line line(int product, int qty, List<String> serials) {
        return new TransferRequest.Line(product, qty, serials);
    }

    private int serialProduct() {
        int p = PRODUCT.getAndIncrement();
        serialProducts.add(p);
        return p;
    }

    private JsonNode products(CatalogClient.ProductIds req) {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode list = root.putObject("data").putArray("products");
        for (Integer id : req.ids()) {
            if (id >= 900000) {
                continue;
            }
            list.addObject().put("id", id).put("code", "SP" + id).put("name", "Sản phẩm " + id).put("unit", "cái")
                    .put("hasSerial", serialProducts.contains(id)).put("deleted", false);
        }
        return root;
    }

    private void receive(int product, int qty, List<String> serials, String cost) {
        stock.receive(new StockReceiveRequest(src, StockMovement.RefType.RECEIPT, REF.getAndIncrement(), 1,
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

    private StockBalance bal(int product, Integer warehouseId) {
        return balances.findByProductIdAndWarehouseId(product, warehouseId).orElseThrow();
    }

    private List<Integer> onHandHoldTransit(int product, Integer warehouseId) {
        StockBalance b = bal(product, warehouseId);
        return List.of(b.getQtyOnHand(), b.getQtyHold(), b.getQtyInTransitIn());
    }

    private StockItem item(String serial) {
        return items.findBySerial(serial).orElseThrow();
    }

    private static Long itemId(TransferView t, int product) {
        return t.items().stream().filter(i -> i.productId() == product).findFirst().orElseThrow().id();
    }

    private static Integer discrepancy(TransferView t, Long itemId, TransferDiscrepancy.Type type) {
        return t.discrepancies().stream().filter(d -> d.itemId().equals(itemId) && d.diffType() == type)
                .findFirst().orElseThrow().id();
    }

    private static void assertCode(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(code);
    }

    /** Chạy các thao tác cùng lúc, mỗi luồng gắn MANAGER (UserContext là ThreadLocal). */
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
