package com.microinvent.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.inventory.domain.StockBalance;
import com.microinvent.inventory.domain.StockHold;
import com.microinvent.inventory.domain.StockItem;
import com.microinvent.inventory.domain.StockMovement;
import com.microinvent.inventory.domain.Warehouse;
import com.microinvent.inventory.repository.StockBalanceRepository;
import com.microinvent.inventory.repository.StockItemRepository;
import com.microinvent.inventory.repository.WarehouseRepository;
import com.microinvent.inventory.service.InternalStockService;
import com.microinvent.inventory.web.dto.StockCommitRequest;
import com.microinvent.inventory.web.dto.StockReceiveRequest;
import com.microinvent.inventory.web.dto.StockReserveRequest;
import com.microinvent.inventory.web.dto.StockReturnInRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * API nội bộ return-in trên MySQL thật: trả hàng thuê tại kho khác (8.5#7) và khách trả hàng đã mua (SRS 3.8) – serial
 * đã có trong hệ thống được nhận lại, không tạo trùng. Máy không có Docker thì bỏ qua.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class ReturnInIntegrationTest {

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

    private static final AtomicInteger PRODUCT = new AtomicInteger(8000);
    private static final AtomicInteger REF = new AtomicInteger(1);

    @Autowired
    InternalStockService stock;
    @Autowired
    WarehouseRepository warehouses;
    @Autowired
    StockBalanceRepository balances;
    @Autowired
    StockItemRepository items;

    private Integer a;
    private Integer b;

    @BeforeEach
    void setUp() {
        a = warehouse("RA" + REF.getAndIncrement());
        b = warehouse("RB" + REF.getAndIncrement());
    }

    @Test
    void rentedSerialReturnedAtOtherWarehouse() {
        int p = PRODUCT.getAndIncrement();
        List<String> sn = List.of("R-" + p + "-1", "R-" + p + "-2");
        receive(a, p, 2, sn, "300");
        int rental = REF.getAndIncrement();
        out(StockHold.RefType.RENTAL, rental, StockMovement.Type.RENT, p, 2, sn);
        assertThat(bal(p, a).getQtyRentedLoaned()).isEqualTo(2);

        // trả 1 serial tốt ở kho B, 1 serial hỏng ở kho A
        stock.returnIn(new StockReturnInRequest(StockMovement.RefType.RENTAL_RETURN, b, a, rental, 1, 1,
                List.of(line(p, 1, List.of(sn.get(0)), StockReceiveRequest.Condition.GOOD, "300"))));
        stock.returnIn(new StockReturnInRequest(StockMovement.RefType.RENTAL_RETURN, a, a, rental, 2, 1,
                List.of(line(p, 1, List.of(sn.get(1)), StockReceiveRequest.Condition.DAMAGED, "300"))));

        assertThat(bal(p, a).getQtyRentedLoaned()).isZero();
        assertThat(List.of(bal(p, a).getQtyOnHand(), bal(p, a).getQtyDamaged())).containsExactly(1, 1);
        assertThat(bal(p, b).getQtyOnHand()).isEqualTo(1);
        assertThat(bal(p, b).getAvgCost()).isEqualByComparingTo("300");
        StockItem u = items.findBySerial(sn.get(0)).orElseThrow();
        assertThat(u.getStatus()).isEqualTo(StockItem.Status.AVAILABLE);
        assertThat(u.getWarehouseId()).isEqualTo(b);
        assertThat(u.getCurrentRefType()).isNull();

        // trả lại lần nữa cùng serial → 409
        assertCode(() -> stock.returnIn(new StockReturnInRequest(StockMovement.RefType.RENTAL_RETURN, b, a, rental, 3,
                1, List.of(line(p, 1, List.of(sn.get(0)), null, null)))), ErrorCode.CONFLICT);
    }

    @Test
    void nonSerialRentalCannotReturnMoreThanRentedOut() {
        int p = PRODUCT.getAndIncrement();
        receive(a, p, 5, null, "10");
        int rental = REF.getAndIncrement();
        out(StockHold.RefType.RENTAL, rental, StockMovement.Type.LOAN, p, 3, null);

        assertCode(() -> stock.returnIn(new StockReturnInRequest(StockMovement.RefType.RENTAL_RETURN, b, a, rental, 1,
                1, List.of(line(p, 4, null, null, null)))), ErrorCode.CONFLICT);
        stock.returnIn(new StockReturnInRequest(StockMovement.RefType.RENTAL_RETURN, b, a, rental, 1, 1,
                List.of(line(p, 3, null, null, null))));
        assertThat(List.of(bal(p, a).getQtyOnHand(), bal(p, a).getQtyRentedLoaned(), bal(p, b).getQtyOnHand()))
                .containsExactly(2, 0, 3);
    }

    @Test
    void soldSerialReturnedByCustomer() {
        int p = PRODUCT.getAndIncrement();
        receive(a, p, 1, List.of("SOLD-" + p), "1000");
        int slip = REF.getAndIncrement();
        out(StockHold.RefType.EXPORT_SLIP, slip, StockMovement.Type.EXPORT, p, 1, List.of("SOLD-" + p));
        assertThat(items.findBySerial("SOLD-" + p).orElseThrow().getStatus()).isEqualTo(StockItem.Status.SOLD);

        // sai phiếu gốc → 409
        assertCode(() -> stock.returnIn(new StockReturnInRequest(StockMovement.RefType.SALES_RETURN, b, null, slip + 999,
                1, 1, List.of(line(p, 1, List.of("SOLD-" + p), null, null)))), ErrorCode.CONFLICT);
        stock.returnIn(new StockReturnInRequest(StockMovement.RefType.SALES_RETURN, b, null, slip, 1, 1,
                List.of(line(p, 1, List.of("SOLD-" + p), null, null))));
        StockItem u = items.findBySerial("SOLD-" + p).orElseThrow();
        assertThat(u.getStatus()).isEqualTo(StockItem.Status.AVAILABLE);
        assertThat(u.getWarehouseId()).isEqualTo(b);
        assertThat(bal(p, b).getQtyOnHand()).isEqualTo(1);
        assertThat(bal(p, b).getAvgCost()).isEqualByComparingTo("1000"); // không gửi unitCost → giá vốn bình quân kho
    }

    @Test
    void invalidRequestsAre4xx() {
        int p = PRODUCT.getAndIncrement();
        assertCode(() -> stock.returnIn(new StockReturnInRequest(StockMovement.RefType.RECEIPT, b, a, 1, 1, 1,
                List.of(line(p, 1, null, null, null)))), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> stock.returnIn(new StockReturnInRequest(StockMovement.RefType.RENTAL_RETURN, b, null, 1, 1, 1,
                List.of(line(p, 1, null, null, null)))), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> stock.returnIn(new StockReturnInRequest(StockMovement.RefType.SALES_RETURN, b, null, 1, 1, 1,
                List.of(line(p, 2, List.of("X"), null, null)))), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> stock.returnIn(new StockReturnInRequest(StockMovement.RefType.SALES_RETURN, 999999, null, 1,
                1, 1, List.of(line(p, 1, null, null, null)))), ErrorCode.NOT_FOUND);
    }

    // ------------------------------------------------------------------ tiện ích

    private void out(StockHold.RefType refType, int refId, StockMovement.Type type, int p, int qty,
            List<String> serials) {
        stock.reserve(new StockReserveRequest(a, refType, refId, 1, null, null,
                List.of(new StockReserveRequest.Line(p, qty, serials))));
        stock.commit(new StockCommitRequest(refType, refId, 1, type));
    }

    private void receive(Integer wh, int p, int qty, List<String> serials, String cost) {
        stock.receive(new StockReceiveRequest(wh, StockMovement.RefType.RECEIPT, REF.getAndIncrement(), 1,
                List.of(new StockReceiveRequest.Line(p, qty, serials, new BigDecimal(cost), null, null))));
    }

    private static StockReturnInRequest.Line line(int p, int qty, List<String> serials,
            StockReceiveRequest.Condition condition, String cost) {
        return new StockReturnInRequest.Line(p, qty, serials, condition, cost == null ? null : new BigDecimal(cost));
    }

    private Integer warehouse(String code) {
        Warehouse w = new Warehouse();
        w.setCode(code);
        w.setName("Kho " + code);
        w.setType(Warehouse.Type.BRANCH);
        w.setAddress("Test");
        w.setStatus(Warehouse.Status.ACTIVE);
        return warehouses.save(w).getId();
    }

    private StockBalance bal(int p, Integer wh) {
        return balances.findByProductIdAndWarehouseId(p, wh).orElseThrow();
    }

    private static void assertCode(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(code);
    }
}
