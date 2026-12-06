package com.microinvent.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.inventory.client.CatalogClient;
import com.microinvent.inventory.client.SettingsClient;
import com.microinvent.inventory.domain.StockBalance;
import com.microinvent.inventory.domain.Warehouse;
import com.microinvent.inventory.repository.StockBalanceRepository;
import com.microinvent.inventory.repository.WarehouseRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T44 – kịch bản đa kho SRS 8.5 phần inventory-service, gọi qua HTTP thật (MockMvc: filter đọc header, kiểm vai trò,
 * kiểm quyền kho, X-Internal-Key, Idempotency-Key, validation, mã lỗi) trên MySQL + Redis thật (Testcontainers).
 * Header X-User-* gắn giống api-gateway; API nội bộ gọi giống procurement / sales / rental (Feign).
 * Phần còn lại của từng kịch bản (phiếu nhập / xuất / thuê, báo cáo) nằm ở test của service đó – xem
 * Docs/Bao_cao_test_W8_Quan.md. Catalog-service được giả lập. Máy không có Docker thì cả lớp được bỏ qua.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class Srs85ScenarioIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4").withUsername("root").withPassword("test");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    private static final String INTERNAL_KEY = "test-internal-key";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("microinvent.tenant.url-template", () -> "jdbc:mysql://" + MYSQL.getHost() + ":"
                + MYSQL.getMappedPort(3306) + "/inventory_%s?createDatabaseIfNotExist=true");
        r.add("microinvent.tenant.username", () -> "root");
        r.add("microinvent.tenant.password", () -> "test");
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        r.add("microinvent.internal.api-key", () -> INTERNAL_KEY);
        r.add("eureka.client.enabled", () -> "false");
        r.add("microinvent.hold.expiry-initial-delay", () -> "1h");
        r.add("microinvent.outbox.initial-delay", () -> "1h");
    }

    private static final AtomicInteger PRODUCT = new AtomicInteger(9000);
    private static final AtomicInteger REF = new AtomicInteger(1);
    private static final ObjectMapper JSON = new ObjectMapper();

    @MockitoBean
    CatalogClient catalog;
    @MockitoBean
    SettingsClient settings;

    @Autowired
    MockMvc mvc;
    @Autowired
    WarehouseRepository warehouses;
    @Autowired
    StockBalanceRepository balances;

    private int a;
    private int b;
    private int c;
    private final List<Integer> serialProducts = new java.util.concurrent.CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        a = warehouse("SA" + REF.getAndIncrement());
        b = warehouse("SB" + REF.getAndIncrement());
        c = warehouse("SC" + REF.getAndIncrement());
        when(catalog.products(any())).thenAnswer(inv -> products(inv.getArgument(0)));
        when(settings.all()).thenReturn(ApiResponse.ok(Map.of()));
    }

    // ------------------------------------------------------------------ kịch bản 8.5

    /** 8.5#1: xác nhận phiếu nhập → chỉ cộng tồn kho nhận; procurement gọi lại cùng Idempotency-Key không cộng 2 lần. */
    @Test
    void s1_receiptAddsStockOnlyAtReceivingWarehouse() throws Exception {
        int p = PRODUCT.getAndIncrement();
        String key = UUID.randomUUID().toString();
        Map<String, Object> body = receiveBody(a, p, 10, null);
        expect(internal("/internal/stock/receive", key, body), 200);
        expect(internal("/internal/stock/receive", key, body), 200); // gọi lại sau timeout
        assertThat(onHand(p, a)).isEqualTo(10);
        assertThat(balances.findByProductIdAndWarehouseId(p, b)).isEmpty();

        JsonNode byProduct = body(expect(as(manager(), get("/api/v1/stocks/products/" + p)), 200));
        assertThat(byProduct.toString()).contains("\"warehouseId\":" + a);
    }

    /** 8.5#2: phiếu xuất ở kho A giữ rồi trừ tồn kho A; kho B cùng sản phẩm không đổi. */
    @Test
    void s2_exportDeductsOnlyExportingWarehouse() throws Exception {
        int p = PRODUCT.getAndIncrement();
        receive(a, p, 10, null);
        receive(b, p, 5, null);
        int slip = REF.getAndIncrement();
        expect(internal("/internal/stock/reserve", null, Map.of("warehouseId", a, "refType", "EXPORT_SLIP",
                "refId", slip, "userId", 1, "lines", List.of(Map.of("productId", p, "qty", 3)))), 200);
        expect(internal("/internal/stock/commit", null, Map.of("refType", "EXPORT_SLIP", "refId", slip,
                "userId", 1, "movementType", "EXPORT")), 200);
        assertThat(onHand(p, a)).isEqualTo(7);
        assertThat(onHand(p, b)).isEqualTo(5);
        // thiếu hàng ở A: 409 STOCK_NOT_ENOUGH, kiểm tồn gợi ý kho B còn hàng
        expectError(internal("/internal/stock/reserve", null, Map.of("warehouseId", a, "refType", "EXPORT_SLIP",
                "refId", REF.getAndIncrement(), "userId", 1, "lines", List.of(Map.of("productId", p, "qty", 8)))),
                409, "STOCK_NOT_ENOUGH");
        JsonNode check = body(expect(internal("/internal/stock/check", null, Map.of("warehouseId", a,
                "items", List.of(Map.of("productId", p, "qty", 8)))), 200));
        assertThat(check.at("/data/enough").asBoolean()).isFalse();
        assertThat(check.at("/data/lines/0/otherWarehouses").findValues("warehouseId"))
                .anyMatch(n -> n.asInt() == b);
    }

    /**
     * 8.5#3, #4: chuyển A→B – thủ kho A lập / gửi / xuất (trừ tồn A, B có hàng đang chuyển đến); thủ kho B nhận thiếu →
     * DISCREPANCY. Thủ kho A không nhận thay kho B được, thủ kho B không xuất thay kho A được.
     */
    @Test
    void s3_s4_transferShipAndReceiveWithShortage() throws Exception {
        int p = PRODUCT.getAndIncrement();
        receive(a, p, 10, null);
        int id = createTransfer(a, b, p, 4);
        expect(as(storekeeper(a), post("/api/v1/transfers/" + id + "/submit")), 200);
        expect(as(manager(), post("/api/v1/transfers/" + id + "/approve")), 200);
        expectError(as(storekeeper(b), post("/api/v1/transfers/" + id + "/ship")), 403, "WAREHOUSE_FORBIDDEN");
        expect(as(storekeeper(a), post("/api/v1/transfers/" + id + "/ship")), 200);
        assertThat(onHand(p, a)).isEqualTo(6);
        assertThat(balances.findByProductIdAndWarehouseId(p, b).orElseThrow().getQtyInTransitIn()).isEqualTo(4);

        long itemId = body(expect(as(storekeeper(b), get("/api/v1/transfers/" + id)), 200))
                .at("/data/items/0/id").asLong();
        Map<String, Object> receive = Map.of("items", List.of(Map.of("itemId", itemId, "qtyReceived", 3)));
        expectError(as(storekeeper(a), post("/api/v1/transfers/" + id + "/receive"), receive), 403,
                "WAREHOUSE_FORBIDDEN");
        JsonNode received = body(expect(as(storekeeper(b), post("/api/v1/transfers/" + id + "/receive"), receive),
                200));
        assertThat(received.at("/data/status").asText()).isEqualTo("DISCREPANCY");
        assertThat(onHand(p, b)).isEqualTo(3);
        // kho C không liên quan không xem được phiếu
        expectError(as(storekeeper(c), get("/api/v1/transfers/" + id)), 403, "WAREHOUSE_FORBIDDEN");
    }

    /** 8.5#5: 2 phiếu xuất cùng lúc giữ cùng 1 serial → đúng 1 thành công, 1 nhận 409. */
    @Test
    void s5_concurrentReserveOfSameSerialOnlyOneWins() throws Exception {
        int p = serialProduct();
        String serial = "S85-" + p;
        receive(a, p, 1, List.of(serial));
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int k = 0; k < 2; k++) {
            int slip = REF.getAndIncrement();
            calls.add(() -> mvc.perform(internal("/internal/stock/reserve", null, Map.of("warehouseId", a,
                    "refType", "EXPORT_SLIP", "refId", slip, "userId", 1,
                    "lines", List.of(Map.of("productId", p, "qty", 1, "serials", List.of(serial))))))
                    .andReturn().getResponse().getStatus());
        }
        assertThat(runConcurrently(calls)).containsExactlyInAnyOrder(200, 409);
        assertThat(balances.findByProductIdAndWarehouseId(p, a).orElseThrow().getQtyHold()).isEqualTo(1);
    }

    /** 8.5#7: hàng cho thuê ở kho A, khách trả tại kho B → tồn về kho B, kho A bớt "đang cho thuê". */
    @Test
    void s7_rentalReturnedAtAnotherWarehouse() throws Exception {
        int p = PRODUCT.getAndIncrement();
        receive(a, p, 5, null);
        int rental = REF.getAndIncrement();
        expect(internal("/internal/stock/reserve", null, Map.of("warehouseId", a, "refType", "RENTAL",
                "refId", rental, "userId", 1, "lines", List.of(Map.of("productId", p, "qty", 2)))), 200);
        expect(internal("/internal/stock/commit", null, Map.of("refType", "RENTAL", "refId", rental, "userId", 1,
                "movementType", "RENT")), 200);
        expect(internal("/internal/stock/return-in", null, Map.of("refType", "RENTAL_RETURN", "warehouseId", b,
                "originWarehouseId", a, "sourceRefId", rental, "refId", REF.getAndIncrement(), "userId", 1,
                "lines", List.of(Map.of("productId", p, "qty", 2)))), 200);
        assertThat(onHand(p, a)).isEqualTo(3);
        assertThat(balances.findByProductIdAndWarehouseId(p, a).orElseThrow().getQtyRentedLoaned()).isZero();
        assertThat(onHand(p, b)).isEqualTo(2);
    }

    /** 8.5#8: kho tạm ngưng → mọi giao dịch đổi tồn ở kho đó bị chặn (409); hoạt động lại thì nhập được. */
    @Test
    void s8_suspendedWarehouseBlocksTransactions() throws Exception {
        int p = PRODUCT.getAndIncrement();
        receive(a, p, 2, null);
        expectError(as(storekeeper(a), patch("/api/v1/warehouses/" + a + "/status"),
                Map.of("status", "SUSPENDED")), 403, "FORBIDDEN"); // chỉ ADMIN
        expect(as(admin(), patch("/api/v1/warehouses/" + a + "/status"), Map.of("status", "SUSPENDED",
                "reason", "Sửa chữa")), 200);
        expectError(internal("/internal/stock/receive", null, receiveBody(a, p, 1, null)), 409, "CONFLICT");
        expectError(as(storekeeper(a), post("/api/v1/holds"), Map.of("warehouseId", a, "productId", p, "qty", 1)),
                409, "CONFLICT");
        expect(as(admin(), patch("/api/v1/warehouses/" + a + "/status"), Map.of("status", "ACTIVE")), 200);
        receive(a, p, 1, null);
        assertThat(onHand(p, a)).isEqualTo(3);
    }

    /** 8.5#9: hủy phiếu chuyển trước khi xuất → nhả hàng giữ kho nguồn; đã xuất thì không hủy được (409). */
    @Test
    void s9_cancelTransferOnlyBeforeShipping() throws Exception {
        int p = PRODUCT.getAndIncrement();
        receive(a, p, 5, null);
        int first = createTransfer(a, b, p, 2);
        expect(as(storekeeper(a), post("/api/v1/transfers/" + first + "/submit")), 200);
        assertThat(balances.findByProductIdAndWarehouseId(p, a).orElseThrow().getQtyHold()).isEqualTo(2);
        expect(as(storekeeper(a), post("/api/v1/transfers/" + first + "/cancel")), 200);
        assertThat(balances.findByProductIdAndWarehouseId(p, a).orElseThrow().getQtyHold()).isZero();

        int second = createTransfer(a, b, p, 1);
        expect(as(storekeeper(a), post("/api/v1/transfers/" + second + "/submit")), 200);
        expect(as(manager(), post("/api/v1/transfers/" + second + "/approve")), 200);
        expect(as(storekeeper(a), post("/api/v1/transfers/" + second + "/ship")), 200);
        expectError(as(storekeeper(a), post("/api/v1/transfers/" + second + "/cancel")), 409, "CONFLICT");
    }

    /** Kiểm kê khóa giao dịch (SRS 3.6): đang kiểm thì nhập / chuyển ở kho đó → 409; duyệt xong mở lại. */
    @Test
    void stocktakeLockBlocksTransactionsUntilApproved() throws Exception {
        int p = PRODUCT.getAndIncrement();
        receive(a, p, 5, null);
        int st = body(expect(as(storekeeper(a), post("/api/v1/stocktakes"), Map.of("warehouseId", a,
                "lockTransactions", true)), 201)).at("/data/id").asInt();
        expectError(internal("/internal/stock/receive", null, receiveBody(a, p, 1, null)), 409, "CONFLICT");
        int tf = createTransfer(a, b, p, 1);
        expectError(as(storekeeper(a), post("/api/v1/transfers/" + tf + "/submit")), 409, "CONFLICT");

        expect(as(storekeeper(a), put("/api/v1/stocktakes/" + st + "/items"), Map.of("items",
                List.of(Map.of("productId", p, "actualQty", 4)))), 200);
        expect(as(storekeeper(a), post("/api/v1/stocktakes/" + st + "/submit")), 200);
        expectError(as(storekeeper(a), post("/api/v1/stocktakes/" + st + "/approve")), 403, "FORBIDDEN");
        expect(as(manager(), post("/api/v1/stocktakes/" + st + "/approve")), 200);
        assertThat(onHand(p, a)).isEqualTo(4);
        receive(a, p, 1, null);
        assertThat(onHand(p, a)).isEqualTo(5);
    }

    // ------------------------------------------------------------------ vượt quyền kho / vai trò

    /** Thủ kho được gán kho A gọi thẳng API (bỏ qua giao diện) trên kho B → 403 WAREHOUSE_FORBIDDEN, không đổi dữ liệu. */
    @Test
    void directApiCallsOnUnassignedWarehouseAreRejected() throws Exception {
        int p = PRODUCT.getAndIncrement();
        receive(b, p, 5, null);
        int transferInB = createTransfer(b, c, p, 1);
        int stocktakeInB = body(expect(as(storekeeper(b), post("/api/v1/stocktakes"), Map.of("warehouseId", b)),
                201)).at("/data/id").asInt();
        String sk = "WAREHOUSE_FORBIDDEN";

        expectError(as(storekeeper(a), get("/api/v1/stocks").param("warehouseId", String.valueOf(b))), 403, sk);
        expectError(as(storekeeper(a), get("/api/v1/stocks/movements").param("warehouseId", String.valueOf(b))),
                403, sk);
        expectError(as(storekeeper(a), post("/api/v1/stocks/damaged"), Map.of("warehouseId", b, "productId", p,
                "qty", 1)), 403, sk);
        expectError(as(storekeeper(a), post("/api/v1/holds"), Map.of("warehouseId", b, "productId", p, "qty", 1)),
                403, sk);
        expectError(as(storekeeper(a), get("/api/v1/holds").param("warehouseId", String.valueOf(b))), 403, sk);
        expectError(as(storekeeper(a), post("/api/v1/transfers"), transferBody(b, a, p, 1)), 403, sk);
        expectError(as(storekeeper(a), get("/api/v1/transfers/" + transferInB)), 403, sk);
        expectError(as(storekeeper(a), post("/api/v1/transfers/" + transferInB + "/submit")), 403, sk);
        expectError(as(storekeeper(a), post("/api/v1/transfers/" + transferInB + "/cancel")), 403, sk);
        expectError(as(storekeeper(a), post("/api/v1/stocktakes"), Map.of("warehouseId", b)), 403, sk);
        expectError(as(storekeeper(a), get("/api/v1/stocktakes").param("warehouseId", String.valueOf(b))), 403, sk);
        expectError(as(storekeeper(a), get("/api/v1/stocktakes/" + stocktakeInB)), 403, sk);
        expectError(as(storekeeper(a), put("/api/v1/stocktakes/" + stocktakeInB + "/items"), Map.of("items",
                List.of(Map.of("productId", p, "actualQty", 0)))), 403, sk);
        expectError(as(storekeeper(a), post("/api/v1/stocktakes/" + stocktakeInB + "/cancel")), 403, sk);
        expectError(as(managerOf(a), post("/api/v1/stocktakes/" + stocktakeInB + "/approve")), 403, sk);

        // danh sách không lộ phiếu của kho khác
        JsonNode list = body(expect(as(storekeeper(a), get("/api/v1/stocktakes")), 200));
        assertThat(list.at("/data/content").findValues("warehouseId")).noneMatch(n -> n.asInt() == b);
        // không có gì bị đổi
        assertThat(onHand(p, b)).isEqualTo(5);
        assertThat(balances.findByProductIdAndWarehouseId(p, b).orElseThrow().getQtyHold()).isZero();
        JsonNode st = body(expect(as(storekeeper(b), get("/api/v1/stocktakes/" + stocktakeInB)), 200));
        assertThat(st.at("/data/status").asText()).isEqualTo("DRAFT");
    }

    @Test
    void missingUserWrongRoleAndMissingInternalKeyAreRejected() throws Exception {
        expectError(post("/api/v1/stocktakes").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("warehouseId", a))), 401, "UNAUTHORIZED");
        expectError(as(user(20L, "SALES", a), post("/api/v1/stocktakes"), Map.of("warehouseId", a)), 403,
                "FORBIDDEN");
        expectError(as(user(21L, "ACCOUNTANT", a), get("/api/v1/stocktakes")), 403, "FORBIDDEN");
        // API nội bộ không qua gateway: thiếu / sai X-Internal-Key → bị chặn, không cộng tồn
        int p = PRODUCT.getAndIncrement();
        int noKey = mvc.perform(post("/internal/stock/receive").header("Idempotency-Key", "k-" + p)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(receiveBody(a, p, 1, null))))
                .andReturn().getResponse().getStatus();
        int wrongKey = mvc.perform(post("/internal/stock/receive").header("X-Internal-Key", "sai")
                .header("Idempotency-Key", "k2-" + p).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(receiveBody(a, p, 1, null)))).andReturn().getResponse().getStatus();
        assertThat(List.of(noKey, wrongKey)).allMatch(s -> s == 401 || s == 403);
        assertThat(balances.findByProductIdAndWarehouseId(p, a)).isEmpty();
        // sai tham số → 400, không rơi vào 500
        expectError(as(manager(), get("/api/v1/stocktakes").param("status", "XYZ")), 400, null);
        expectError(as(manager(), get("/api/v1/stocktakes").param("sort", "warehouseId; drop")), 400, null);
        expectError(as(storekeeper(a), post("/api/v1/stocktakes"), Map.of("note", "thiếu kho")), 400, null);
        expectError(as(manager(), get("/api/v1/stocktakes/999999")), 404, "NOT_FOUND");
    }

    // ------------------------------------------------------------------ tiện ích HTTP

    private record User(long id, String role, String warehouseIds, boolean all) {
    }

    private static User storekeeper(int warehouseId) {
        return new User(10L + warehouseId, "STOREKEEPER", String.valueOf(warehouseId), false);
    }

    private static User managerOf(int warehouseId) {
        return new User(500L + warehouseId, "MANAGER", String.valueOf(warehouseId), false);
    }

    private static User manager() {
        return new User(7L, "MANAGER", "", true);
    }

    private static User admin() {
        return new User(1L, "ADMIN", "", true);
    }

    private static User user(long id, String role, int warehouseId) {
        return new User(id, role, String.valueOf(warehouseId), false);
    }

    private static MockHttpServletRequestBuilder as(User u, MockHttpServletRequestBuilder req) {
        return req.header("X-User-Id", u.id()).header("X-User-Name", "u" + u.id()).header("X-User-Roles", u.role())
                .header("X-Warehouse-Ids", u.warehouseIds()).header("X-All-Warehouses", u.all());
    }

    private static MockHttpServletRequestBuilder as(User u, MockHttpServletRequestBuilder req, Object body)
            throws Exception {
        return as(u, req).contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
    }

    private static MockHttpServletRequestBuilder internal(String path, String idempotencyKey, Object body)
            throws Exception {
        return post(path).header("X-Internal-Key", INTERNAL_KEY)
                .header("Idempotency-Key", idempotencyKey != null ? idempotencyKey : UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
    }

    private MvcResult expect(MockHttpServletRequestBuilder req, int status) throws Exception {
        MvcResult r = mvc.perform(req).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(status);
        return r;
    }

    private void expectError(MockHttpServletRequestBuilder req, int status, String code) throws Exception {
        JsonNode body = body(expect(req, status));
        assertThat(body.path("success").asBoolean()).isFalse();
        if (code != null) {
            assertThat(body.at("/error/code").asText()).isEqualTo(code);
        }
    }

    private static JsonNode body(MvcResult r) throws Exception {
        return JSON.readTree(r.getResponse().getContentAsByteArray());
    }

    private int createTransfer(int from, int to, int product, int qty) throws Exception {
        return body(expect(as(storekeeper(from), post("/api/v1/transfers"), transferBody(from, to, product, qty)),
                201)).at("/data/id").asInt();
    }

    private static Map<String, Object> transferBody(int from, int to, int product, int qty) {
        return Map.of("fromWarehouseId", from, "toWarehouseId", to, "items",
                List.of(Map.of("productId", product, "qtySent", qty)));
    }

    private void receive(int warehouseId, int product, int qty, List<String> serials) throws Exception {
        expect(internal("/internal/stock/receive", null, receiveBody(warehouseId, product, qty, serials)), 200);
    }

    private static Map<String, Object> receiveBody(int warehouseId, int product, int qty, List<String> serials) {
        Map<String, Object> line = new java.util.HashMap<>(Map.of("productId", product, "qty", qty,
                "unitCost", 100));
        if (serials != null) {
            line.put("serials", serials);
        }
        return Map.of("warehouseId", warehouseId, "refType", "RECEIPT", "refId", REF.getAndIncrement(),
                "userId", 1, "lines", List.of(line));
    }

    private int onHand(int product, int warehouseId) {
        return balances.findByProductIdAndWarehouseId(product, warehouseId).map(StockBalance::getQtyOnHand)
                .orElse(0);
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
            list.addObject().put("id", id).put("code", "SP" + id).put("name", "Sản phẩm " + id).put("unit", "cái")
                    .put("hasSerial", serialProducts.contains(id)).put("deleted", false);
        }
        return root;
    }

    private int warehouse(String code) {
        Warehouse w = new Warehouse();
        w.setCode(code);
        w.setName("Kho " + code);
        w.setType(Warehouse.Type.BRANCH);
        w.setAddress("Test");
        w.setStatus(Warehouse.Status.ACTIVE);
        return warehouses.save(w).getId();
    }

    private static <T> List<T> runConcurrently(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        for (Callable<T> task : tasks) {
            futures.add(pool.submit(() -> {
                start.await();
                return task.call();
            }));
        }
        start.countDown();
        List<T> results = new ArrayList<>();
        for (Future<T> f : futures) {
            results.add(f.get());
        }
        pool.shutdown();
        return results;
    }
}
