package com.microinvent.rental;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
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
import com.microinvent.rental.client.CatalogClient;
import com.microinvent.rental.client.InventoryClient;
import com.microinvent.rental.domain.RentalContract;
import com.microinvent.rental.domain.RentalReturnItem;
import com.microinvent.rental.repository.RentalContractRepository;
import com.microinvent.rental.service.RentalService;
import com.microinvent.rental.web.dto.RentalRequest;
import com.microinvent.rental.web.dto.RentalResponse;
import com.microinvent.rental.web.dto.RentalReturnRequest;
import com.microinvent.rental.web.dto.RentalUpdateRequest;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Cho thuê / mượn trên MySQL thật (Testcontainers): lập phiếu (giữ + trừ tồn), trả một phần tại kho khác (8.5#7), phạt
 * quá hạn ≥ 10 ngày, trừ cọc, gia hạn, hủy, lỗi 4xx. inventory / catalog được giả lập; "hôm nay" cố định 2026-12-10.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class RentalIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4").withUsername("root").withPassword("test");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("microinvent.tenant.url-template", () -> "jdbc:mysql://" + MYSQL.getHost() + ":"
                + MYSQL.getMappedPort(3306) + "/rental_%s?createDatabaseIfNotExist=true");
        r.add("microinvent.tenant.username", () -> "root");
        r.add("microinvent.tenant.password", () -> "test");
        r.add("microinvent.internal.api-key", () -> "test-internal-key");
        r.add("eureka.client.enabled", () -> "false");
        r.add("microinvent.outbox.initial-delay", () -> "1h");
    }

    static final LocalDate TODAY = LocalDate.of(2026, 12, 10);

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(Instant.parse("2026-12-10T03:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UserContext MANAGER = new UserContext(7L, "manager", Set.of("MANAGER"), Set.of(), true, null);
    private static final int PLAIN = 11;   // giá thuê mặc định 50.000/ngày
    private static final int SERIAL = 12;  // có serial, giá thuê mặc định 200.000/ngày
    private static final int NO_RATE = 13; // chưa có giá thuê

    @MockitoBean
    InventoryClient inventory;
    @MockitoBean
    CatalogClient catalog;

    @Autowired
    RentalService rentals;
    @Autowired
    RentalContractRepository contracts;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        reset(inventory, catalog);
        when(catalog.products(any())).thenAnswer(inv -> products(inv.getArgument(0)));
        when(catalog.partners(any())).thenReturn(JSON.createObjectNode().set("data", JSON.createObjectNode()
                .set("customers", JSON.createArrayNode().add(JSON.createObjectNode().put("id", 5).put("code", "KH05")
                        .put("name", "Công ty A").put("deleted", false)))));
        when(inventory.reserve(anyString(), any())).thenReturn(ok());
        when(inventory.commit(anyString(), any())).thenReturn(JSON.createObjectNode().set("data",
                JSON.createObjectNode().set("unitCosts", JSON.createArrayNode()
                        .add(JSON.createObjectNode().put("productId", PLAIN).put("unitCost", 1000))
                        .add(JSON.createObjectNode().put("productId", SERIAL).put("unitCost", 9000)))));
        when(inventory.returnIn(anyString(), any())).thenReturn(ok());
        UserContextHolder.set(MANAGER);
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void createRentReservesCommitsAndComputesRent() {
        RentalResponse r = rentals.create(rent(TODAY, TODAY.plusDays(5), "1000000",
                line(PLAIN, 3, null, null), line(SERIAL, 2, null, List.of("SN-1", "SN-2"))));

        assertThat(r.code()).matches("PCT-2026-\\d{4}");
        assertThat(r.status()).isEqualTo(RentalContract.Status.ACTIVE);
        // (3 × 50.000 + 2 × 200.000) × 5 ngày
        assertThat(r.totalRent()).isEqualByComparingTo("2750000");
        assertThat(r.items()).extracting(RentalResponse.RentalItemView::unitCost)
                .usingElementComparator(BigDecimal::compareTo).containsExactly(new BigDecimal("1000"), new BigDecimal("9000"));
        assertThat(r.customerSnapshot()).containsEntry("name", "Công ty A");

        ArgumentCaptor<InventoryClient.ReserveRequest> reserve = ArgumentCaptor.forClass(InventoryClient.ReserveRequest.class);
        verify(inventory).reserve(eq("RENTAL:" + r.id() + ":reserve"), reserve.capture());
        assertThat(reserve.getValue().refType()).isEqualTo("RENTAL");
        assertThat(reserve.getValue().lines()).extracting(InventoryClient.ReserveLine::serials)
                .containsExactly(null, List.of("SN-1", "SN-2"));
        verify(inventory).commit(eq("RENTAL:" + r.id() + ":commit"),
                eq(new InventoryClient.CommitRequest("RENTAL", r.id(), 7, "RENT")));
        assertThat(jdbc.queryForList("SELECT event_type FROM outbox_events WHERE aggregate_id = ?", String.class, r.id()))
                .containsExactly("rental.created");
    }

    @Test
    void loanHasNoRentAndUsesLoanPrefix() {
        RentalResponse r = rentals.create(new RentalRequest(RentalContract.Type.LOAN, 1, 5, null, TODAY.plusDays(3),
                null, null, List.of(line(PLAIN, 2, null, null))));
        assertThat(r.code()).startsWith("PCM-");
        assertThat(r.totalRent()).isEqualByComparingTo("0");
        verify(inventory).commit(anyString(), eq(new InventoryClient.CommitRequest("RENTAL", r.id(), 7, "LOAN")));
    }

    @Test
    void stockShortageIs409AndNothingSaved() {
        long before = contracts.count();
        when(inventory.reserve(anyString(), any())).thenThrow(new BusinessException(ErrorCode.STOCK_NOT_ENOUGH));
        assertCode(() -> rentals.create(rent(TODAY, TODAY.plusDays(2), null, line(PLAIN, 99, null, null))),
                ErrorCode.STOCK_NOT_ENOUGH);
        assertThat(contracts.count()).isEqualTo(before);
        verify(inventory, never()).commit(anyString(), any());
    }

    @Test
    void commitFailureReleasesHold() {
        when(inventory.commit(anyString(), any())).thenThrow(new BusinessException(ErrorCode.CONFLICT, "Kho khóa"));
        assertCode(() -> rentals.create(rent(TODAY, TODAY.plusDays(2), null, line(PLAIN, 1, null, null))),
                ErrorCode.CONFLICT);
        verify(inventory).release(anyString(), any());
    }

    @Test
    void partialReturnAtOtherWarehouseThenLateReturnWithPenaltyAndDeposit() {
        // thuê từ 01/11, hạn 20/11 → hôm nay 10/12 quá hạn 20 ngày
        RentalResponse r = rentals.create(rent(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 20), "500000",
                line(PLAIN, 3, null, null), line(SERIAL, 2, null, List.of("SN-A", "SN-B"))));
        Long plainItem = r.items().get(0).id();
        Long serialItem = r.items().get(1).id();

        // lần 1: trả đúng hạn (18/11) tại kho 2, 1 cái thường + 1 serial
        r = rentals.returnItems(r.id(), new RentalReturnRequest(2, LocalDate.of(2026, 11, 18), null, List.of(
                new RentalReturnRequest.ReturnLine(plainItem, 1, null, null),
                new RentalReturnRequest.ReturnLine(serialItem, 1, List.of("SN-A"), RentalReturnItem.Condition.DAMAGED))));
        assertThat(r.status()).isEqualTo(RentalContract.Status.PARTIAL_RETURNED);
        assertThat(r.penaltyAmount()).isEqualByComparingTo("0");
        Integer firstReturn = r.returns().get(0).id();
        ArgumentCaptor<InventoryClient.ReturnInRequest> in = ArgumentCaptor.forClass(InventoryClient.ReturnInRequest.class);
        verify(inventory).returnIn(eq("RENTAL_RETURN:" + firstReturn), in.capture());
        assertThat(in.getValue().warehouseId()).isEqualTo(2);
        assertThat(in.getValue().originWarehouseId()).isEqualTo(1);
        assertThat(in.getValue().sourceRefId()).isEqualTo(r.id());
        assertThat(in.getValue().lines()).extracting(InventoryClient.ReturnLine::condition, InventoryClient.ReturnLine::unitCost)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("GOOD", new BigDecimal("1000.00")),
                        org.assertj.core.groups.Tuple.tuple("DAMAGED", new BigDecimal("9000.00")));

        // serial đã trả / không thuộc phiếu → 400; trả quá số còn lại → 400
        Integer id = r.id();
        assertCode(() -> rentals.returnItems(id, new RentalReturnRequest(1, null, null,
                List.of(new RentalReturnRequest.ReturnLine(serialItem, 1, List.of("SN-A"), null)))), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> rentals.returnItems(id, new RentalReturnRequest(1, null, null,
                List.of(new RentalReturnRequest.ReturnLine(plainItem, 3, null, null)))), ErrorCode.VALIDATION_ERROR);

        // lần 2: trả nốt hôm nay, quá hạn 20 ngày ≥ 10 → phạt (2 × 50.000 + 1 × 200.000) × 20 = 6.000.000, cọc trừ 500.000
        r = rentals.returnItems(id, new RentalReturnRequest(1, null, "Trả trễ", List.of(
                new RentalReturnRequest.ReturnLine(plainItem, 2, null, null),
                new RentalReturnRequest.ReturnLine(serialItem, 1, List.of("SN-B"), null))));
        assertThat(r.status()).isEqualTo(RentalContract.Status.RETURNED);
        assertThat(r.returns().get(1).overdueDays()).isEqualTo(20);
        assertThat(r.penaltyAmount()).isEqualByComparingTo("6000000");
        assertThat(r.depositDeducted()).isEqualByComparingTo("500000");
        assertThat(r.depositRemaining()).isEqualByComparingTo("0");
        assertThat(r.items().get(1).returnedSerials()).containsExactly("SN-A", "SN-B");
        assertThat(r.returns()).extracting(RentalResponse.RentalReturnView::code).allMatch(c -> c.startsWith("PTH-"));

        assertCode(() -> rentals.returnItems(id, new RentalReturnRequest(1, null, null,
                List.of(new RentalReturnRequest.ReturnLine(plainItem, 1, null, null)))), ErrorCode.CONFLICT);
        assertThat(jdbc.queryForList("SELECT event_type FROM outbox_events WHERE aggregate_id = ? ORDER BY id",
                String.class, id)).containsExactly("rental.created", "rental.returned", "rental.returned");
    }

    @Test
    void overdueUnderGraceDaysHasNoPenalty() {
        RentalResponse r = rentals.create(rent(LocalDate.of(2026, 11, 25), LocalDate.of(2026, 12, 1), "100000",
                line(PLAIN, 1, null, null)));
        r = rentals.returnItems(r.id(), new RentalReturnRequest(1, null, null,
                List.of(new RentalReturnRequest.ReturnLine(r.items().get(0).id(), 1, null, null))));
        assertThat(r.returns().get(0).overdueDays()).isEqualTo(9);
        assertThat(r.penaltyAmount()).isEqualByComparingTo("0");
        assertThat(r.depositRemaining()).isEqualByComparingTo("100000");
    }

    @Test
    void extendRecomputesRentAndValidates() {
        RentalResponse r = rentals.create(rent(TODAY, TODAY.plusDays(2), "100000", line(PLAIN, 1, null, null)));
        r = rentals.update(r.id(), new RentalUpdateRequest(TODAY.plusDays(6), null, "Khách xin gia hạn"));
        assertThat(r.totalRent()).isEqualByComparingTo("300000");
        Integer id = r.id();
        assertCode(() -> rentals.update(id, new RentalUpdateRequest(TODAY, null, null)), ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void cancelReturnsEverythingToOriginOnlyBeforeAnyReturn() {
        RentalResponse r = rentals.create(rent(TODAY, TODAY.plusDays(2), null, line(PLAIN, 2, null, null)));
        r = rentals.cancel(r.id());
        assertThat(r.status()).isEqualTo(RentalContract.Status.CANCELLED);
        ArgumentCaptor<InventoryClient.ReturnInRequest> in = ArgumentCaptor.forClass(InventoryClient.ReturnInRequest.class);
        verify(inventory).returnIn(anyString(), in.capture());
        assertThat(in.getValue().warehouseId()).isEqualTo(1);
        assertThat(in.getValue().refId()).isEqualTo(r.returns().get(0).id());
        assertThat(in.getValue().lines()).singleElement().extracting(InventoryClient.ReturnLine::qty).isEqualTo(2);
        Integer id = r.id();
        assertThat(jdbc.queryForObject("""
                SELECT JSON_UNQUOTE(JSON_EXTRACT(payload, '$.status')) FROM outbox_events
                 WHERE aggregate_id = ? AND event_type = 'rental.returned'
                """, String.class, id)).isEqualTo("CANCELLED");
        assertCode(() -> rentals.cancel(id), ErrorCode.CONFLICT);
        assertCode(() -> rentals.update(id, new RentalUpdateRequest(TODAY.plusDays(9), null, null)), ErrorCode.CONFLICT);

        RentalResponse s = rentals.create(rent(TODAY, TODAY.plusDays(2), null, line(PLAIN, 2, null, null)));
        rentals.returnItems(s.id(), new RentalReturnRequest(1, null, null,
                List.of(new RentalReturnRequest.ReturnLine(s.items().get(0).id(), 1, null, null))));
        assertCode(() -> rentals.cancel(s.id()), ErrorCode.CONFLICT);
    }

    @Test
    void clientErrorsAre4xx() {
        assertCode(() -> rentals.create(rent(TODAY, TODAY, null, line(PLAIN, 1, null, null))), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> rentals.create(rent(TODAY.plusDays(1), TODAY.plusDays(3), null, line(PLAIN, 1, null, null))),
                ErrorCode.VALIDATION_ERROR);
        assertCode(() -> rentals.create(rent(TODAY, TODAY.plusDays(3), null, line(SERIAL, 2, null, List.of("X")))),
                ErrorCode.VALIDATION_ERROR);
        assertCode(() -> rentals.create(rent(TODAY, TODAY.plusDays(3), null, line(NO_RATE, 1, null, null))),
                ErrorCode.VALIDATION_ERROR);
        assertCode(() -> rentals.create(rent(TODAY, TODAY.plusDays(3), null, line(999, 1, null, null))),
                ErrorCode.VALIDATION_ERROR);
        assertCode(() -> rentals.create(new RentalRequest(RentalContract.Type.LOAN, 1, 5, null, TODAY.plusDays(3), null,
                null, List.of(line(PLAIN, 1, new BigDecimal("5"), null)))), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> rentals.create(new RentalRequest(RentalContract.Type.RENT, 1, 404, null, TODAY.plusDays(3),
                null, null, List.of(line(PLAIN, 1, null, null)))), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> rentals.get(999999), ErrorCode.NOT_FOUND);
        assertCode(() -> rentals.dueSoon(-1, null, PageRequest.of(0, 5)), ErrorCode.BAD_REQUEST);
    }

    @Test
    void amountsOverDecimalColumnAre400NotConflict() {
        // tiền thuê vượt DECIMAL(18,2) khi lập phiếu: 400, chưa giữ hàng
        assertCode(() -> rentals.create(rent(TODAY, TODAY.plusDays(3), null,
                line(PLAIN, 1, new BigDecimal("9999999999999999.99"), null))), ErrorCode.VALIDATION_ERROR);
        verify(inventory, never()).reserve(anyString(), any());

        // gia hạn tới năm 9999 làm tiền thuê vượt cột: 400, hạn trả giữ nguyên
        RentalResponse r = rentals.create(rent(TODAY, TODAY.plusDays(2), null,
                line(PLAIN, 1, new BigDecimal("10000000000"), null)));
        Integer id = r.id();
        assertCode(() -> rentals.update(id, new RentalUpdateRequest(LocalDate.of(9999, 12, 31), null, null)),
                ErrorCode.VALIDATION_ERROR);
        assertThat(rentals.get(id).dueDate()).isEqualTo(TODAY.plusDays(2));

        // tiền phạt vượt cột: thuê 1 ngày (01/11 → 02/11) giá 10^15, trả hôm nay quá hạn 38 ngày → 400, chưa nhận hàng
        RentalResponse late = rentals.create(rent(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 2), null,
                line(PLAIN, 1, new BigDecimal("1000000000000000"), null)));
        assertCode(() -> rentals.returnItems(late.id(), new RentalReturnRequest(1, null, null,
                List.of(new RentalReturnRequest.ReturnLine(late.items().get(0).id(), 1, null, null)))),
                ErrorCode.VALIDATION_ERROR);
        verify(inventory, never()).returnIn(anyString(), any());
    }

    @Test
    void warehouseAccessIsChecked() {
        RentalResponse r = rentals.create(rent(TODAY, TODAY.plusDays(3), null, line(PLAIN, 2, null, null)));
        UserContextHolder.set(new UserContext(9L, "kho2", Set.of("STOREKEEPER"), Set.of(2L), false, null));
        assertCode(() -> rentals.get(r.id()), ErrorCode.WAREHOUSE_FORBIDDEN);
        assertCode(() -> rentals.create(rent(TODAY, TODAY.plusDays(3), null, line(PLAIN, 1, null, null))),
                ErrorCode.WAREHOUSE_FORBIDDEN);
        assertCode(() -> rentals.returnItems(r.id(), new RentalReturnRequest(3, null, null,
                List.of(new RentalReturnRequest.ReturnLine(r.items().get(0).id(), 1, null, null)))), ErrorCode.WAREHOUSE_FORBIDDEN);
        // thủ kho 2 nhận trả tại kho 2 → được, sau đó xem được phiếu
        rentals.returnItems(r.id(), new RentalReturnRequest(2, null, null,
                List.of(new RentalReturnRequest.ReturnLine(r.items().get(0).id(), 1, null, null))));
        assertThat(rentals.get(r.id()).returns()).hasSize(1);
        assertThat(rentals.list(null, null, null, null, null, null, null, PageRequest.of(0, 50)).content())
                .noneMatch(x -> x.id().equals(r.id())); // danh sách theo kho xuất
    }

    @Test
    void dueSoonAndOverdueFilters() {
        RentalResponse soon = rentals.create(rent(TODAY, TODAY.plusDays(5), null, line(PLAIN, 1, null, null)));
        RentalResponse later = rentals.create(rent(TODAY, TODAY.plusDays(30), null, line(PLAIN, 1, null, null)));
        RentalResponse late = rentals.create(rent(TODAY.minusDays(10), TODAY.minusDays(2), null, line(PLAIN, 1, null, null)));

        List<Integer> due = rentals.dueSoon(null, null, PageRequest.of(0, 100)).content().stream()
                .map(RentalResponse::id).toList();
        assertThat(due).contains(soon.id(), late.id()).doesNotContain(later.id());
        List<RentalResponse> overdue = rentals.list(null, null, null, null, true, null, null, PageRequest.of(0, 100))
                .content();
        assertThat(overdue).extracting(RentalResponse::id).contains(late.id()).doesNotContain(soon.id());
        assertThat(overdue.stream().filter(x -> x.id().equals(late.id())).findFirst().orElseThrow().overdueDays())
                .isEqualTo(2);
    }

    // ------------------------------------------------------------------ tiện ích

    private static RentalRequest rent(LocalDate start, LocalDate due, String deposit, RentalRequest.RentalLine... lines) {
        return new RentalRequest(RentalContract.Type.RENT, 1, 5, start, due,
                deposit == null ? null : new BigDecimal(deposit), null, List.of(lines));
    }

    private static RentalRequest.RentalLine line(int product, int qty, BigDecimal rate, List<String> serials) {
        return new RentalRequest.RentalLine(product, qty, rate, serials);
    }

    private static JsonNode products(CatalogClient.ProductIds req) {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode list = root.putObject("data").putArray("products");
        for (Integer id : req.ids()) {
            if (id != PLAIN && id != SERIAL && id != NO_RATE) {
                continue;
            }
            ObjectNode p = list.addObject().put("id", id).put("code", "SP" + id).put("name", "Sản phẩm " + id)
                    .put("unit", "cái").put("hasSerial", id == SERIAL).put("deleted", false);
            if (id == PLAIN) {
                p.put("defaultRentPricePerDay", 50000);
            } else if (id == SERIAL) {
                p.put("defaultRentPricePerDay", 200000);
            }
        }
        return root;
    }

    private static JsonNode ok() {
        return JSON.createObjectNode().put("success", true).set("data", JSON.createObjectNode());
    }

    private static void assertCode(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(code);
    }
}
