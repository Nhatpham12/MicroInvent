package com.microinvent.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.matches;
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
import com.microinvent.sales.client.CatalogClient;
import com.microinvent.sales.client.InventoryClient;
import com.microinvent.sales.domain.ExportSlip;
import com.microinvent.sales.domain.Payment;
import com.microinvent.sales.domain.SalesReturn;
import com.microinvent.sales.domain.SalesReturnItem;
import com.microinvent.sales.domain.VatRate;
import com.microinvent.sales.repository.SalesDocumentDao;
import com.microinvent.sales.repository.SalesReturnRepository;
import com.microinvent.sales.service.ExportSlipService;
import com.microinvent.sales.service.PaymentService;
import com.microinvent.sales.service.SalesReturnService;
import com.microinvent.sales.web.dto.ExportSlipRequest;
import com.microinvent.sales.web.dto.ExportSlipResponse;
import com.microinvent.sales.web.dto.PaymentRequest;
import com.microinvent.sales.web.dto.SalesReturnRequest;
import com.microinvent.sales.web.dto.SalesReturnResponse;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Đổi / trả hàng trên MySQL thật (Testcontainers): báo giá theo bảng phí (cấu hình tạm trong application.yml), trả hàng,
 * đổi cao hơn / thấp hơn (lập + xuất phiếu hàng đổi), không trả quá số đã bán / trả serial 2 lần, quá hạn, lỗi 4xx.
 * inventory / catalog được giả lập. Phiếu gốc: 5 × SP 21 giá 100.000 + 2 × SP 22 (serial) giá 1.000.000, VAT 10%.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class SalesReturnIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4").withUsername("root").withPassword("test");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("microinvent.tenant.url-template", () -> "jdbc:mysql://" + MYSQL.getHost() + ":"
                + MYSQL.getMappedPort(3306) + "/sales_%s?createDatabaseIfNotExist=true");
        r.add("microinvent.tenant.username", () -> "root");
        r.add("microinvent.tenant.password", () -> "test");
        r.add("microinvent.internal.api-key", () -> "test-internal-key");
        r.add("eureka.client.enabled", () -> "false");
        r.add("microinvent.outbox.initial-delay", () -> "1h");
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UserContext MANAGER = new UserContext(7L, "manager", Set.of("MANAGER"), Set.of(), true, null);
    private static final int PLAIN = 21;
    private static final int SERIAL = 22;
    private static final int OTHER = 23; // hàng đổi, giá bán mặc định 500.000

    @MockitoBean
    InventoryClient inventory;
    @MockitoBean
    CatalogClient catalog;

    @Autowired
    SalesReturnService service;
    @Autowired
    ExportSlipService exportSlips;
    @Autowired
    SalesReturnRepository returns;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    SalesDocumentDao documents;
    @Autowired
    PaymentService payments;

    private static int serialSeq = 1;
    private ExportSlipResponse slip;
    private Long plainItem;
    private Long serialItem;
    private List<String> serials;

    @BeforeEach
    void setUp() {
        reset(inventory, catalog);
        UserContextHolder.set(MANAGER);
        when(catalog.products(any())).thenAnswer(inv -> products(inv.getArgument(0)));
        when(catalog.partners(any())).thenReturn(JSON.createObjectNode().set("data", JSON.createObjectNode()
                .set("customers", JSON.createArrayNode().add(JSON.createObjectNode().put("id", 5).put("code", "KH05")
                        .put("name", "Khách A").put("deleted", false)))));
        when(inventory.reserve(anyString(), any())).thenReturn(ok());
        when(inventory.release(anyString(), any())).thenReturn(ok());
        when(inventory.returnIn(anyString(), any())).thenReturn(ok());
        when(inventory.commit(anyString(), any())).thenReturn(JSON.createObjectNode().set("data",
                JSON.createObjectNode().set("unitCosts", JSON.createArrayNode()
                        .add(JSON.createObjectNode().put("productId", PLAIN).put("unitCost", 60000))
                        .add(JSON.createObjectNode().put("productId", SERIAL).put("unitCost", 700000))
                        .add(JSON.createObjectNode().put("productId", OTHER).put("unitCost", 300000)))));

        serials = List.of("SR-" + serialSeq++, "SR-" + serialSeq++);
        slip = exportSlips.create(new ExportSlipRequest(1, ExportSlip.ExportType.SALE, 5, null, null, VatRate.V10, null,
                null, null, null, List.of(new ExportSlipRequest.Line(PLAIN, 5, new BigDecimal("100000"), null),
                        new ExportSlipRequest.Line(SERIAL, 2, new BigDecimal("1000000"), serials))));
        exportSlips.confirm(slip.id());
        slip = exportSlips.export(slip.id());
        plainItem = slip.lines().get(0).id();
        serialItem = slip.lines().get(1).id();
        exportedDaysAgo(3);
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void returnWithin7DaysCosts10PercentAndCompletes() throws Exception {
        SalesReturnResponse q = service.quote(req(2, List.of(item(plainItem, 2, null)), null));
        assertThat(q.returnType()).isEqualTo(SalesReturn.Type.RETURN);
        assertThat(q.daysSinceDelivery()).isEqualTo(3);
        assertThat(q.returnValue()).isEqualByComparingTo("220000"); // 2 × 100.000 + VAT 10%
        assertThat(q.feeRate()).isEqualByComparingTo("10");
        assertThat(q.feeAmount()).isEqualByComparingTo("22000");
        assertThat(q.refundAmount()).isEqualByComparingTo("198000");
        assertThat(q.id()).isNull();

        SalesReturnResponse r = service.create(req(2, List.of(item(plainItem, 2, null),
                new SalesReturnRequest.ReturnLine(serialItem, 1, List.of(serials.get(0)), SalesReturnItem.Condition.DAMAGED)),
                null));
        assertThat(r.code()).matches("PDT-\\d{4}-\\d{4}");
        assertThat(r.status()).isEqualTo(SalesReturn.Status.DRAFT);
        r = service.complete(r.id());
        assertThat(r.status()).isEqualTo(SalesReturn.Status.COMPLETED);

        ArgumentCaptor<InventoryClient.ReturnInRequest> in = ArgumentCaptor.forClass(InventoryClient.ReturnInRequest.class);
        // khóa cố định: phiếu + thời điểm tạo phiếu
        verify(inventory).returnIn(matches("SALES_RETURN:" + r.id() + ":\\d+"), in.capture());
        assertThat(in.getValue().refType()).isEqualTo("SALES_RETURN");
        assertThat(in.getValue().warehouseId()).isEqualTo(2);
        assertThat(in.getValue().sourceRefId()).isEqualTo(slip.id());
        assertThat(in.getValue().refId()).isEqualTo(r.id());
        assertThat(in.getValue().lines()).extracting(InventoryClient.ReturnLine::condition,
                l -> l.unitCost().stripTrailingZeros().toPlainString())
                .containsExactly(org.assertj.core.groups.Tuple.tuple("GOOD", "60000"),
                        org.assertj.core.groups.Tuple.tuple("DAMAGED", "700000"));
        assertThat(jdbc.queryForList("SELECT event_type FROM outbox_events WHERE aggregate_type = 'SALES_RETURN' "
                + "AND aggregate_id = ? AND event_type <> 'audit.log'", String.class, r.id()))
                .containsExactly("return.completed");
        // Nhật ký thao tác: lập phiếu + hoàn tất
        assertThat(jdbc.queryForList("SELECT JSON_UNQUOTE(JSON_EXTRACT(payload, '$.action')) FROM outbox_events "
                + "WHERE aggregate_type = 'SALES_RETURN' AND aggregate_id = ? AND event_type = 'audit.log' ORDER BY id",
                String.class, r.id())).containsExactly("CREATE", "COMPLETE");
        // payload cho report-service (Docs/api/report-events.md): kho / khách / nhân viên của phiếu bán gốc
        com.fasterxml.jackson.databind.JsonNode ev = JSON.readTree(jdbc.queryForObject("SELECT payload FROM "
                + "outbox_events WHERE aggregate_type = 'SALES_RETURN' AND aggregate_id = ? "
                + "AND event_type = 'return.completed'", String.class, r.id()));
        assertThat(ev.path("warehouseId").asInt()).isEqualTo(1);
        assertThat(ev.path("returnWarehouseId").asInt()).isEqualTo(2);
        assertThat(ev.path("customerId").asInt()).isEqualTo(5);
        assertThat(ev.path("salesUserId").asInt()).isEqualTo(7);
        assertThat(ev.path("returnDate").asText()).isEqualTo(r.completedAt().toLocalDate().toString());
        assertThat(ev.path("feeAmount").decimalValue()).isEqualByComparingTo(r.feeAmount());
        assertThat(ev.path("lines")).extracting(l -> l.path("productId").asInt(), l -> l.path("qty").asInt(),
                l -> l.path("unitPrice").decimalValue().stripTrailingZeros().toPlainString())
                .containsExactly(org.assertj.core.groups.Tuple.tuple(PLAIN, 2, "100000"),
                        org.assertj.core.groups.Tuple.tuple(SERIAL, 1, "1000000"));

        Integer id = r.id();
        assertCode(() -> service.complete(id), ErrorCode.CONFLICT);
        assertCode(() -> service.cancel(id), ErrorCode.CONFLICT);

        // công nợ: phiếu gốc 2.750.000 chưa thu; trả 1.320.000 − phí 132.000 = 1.188.000 trừ vào nợ phiếu gốc,
        // khách chưa trả đồng nào nên không có tiền hoàn
        assertThat(r.refundAmount()).isEqualByComparingTo("0");
        SalesDocumentDao.SlipRow orig = documents.findSlip(slip.id()).orElseThrow();
        assertThat(orig.returnedCredit()).isEqualByComparingTo("1188000");
        assertThat(orig.outstanding()).isEqualByComparingTo("1562000");
        assertThat(orig.paymentStatus()).isEqualTo("PARTIAL");
        assertThat(documents.unpaidSaleSlips(null, null, 5)).filteredOn(x -> x.id().equals(slip.id()))
                .singleElement().extracting(SalesDocumentDao.SlipRow::outstanding)
                .satisfies(o -> assertThat(o).isEqualByComparingTo("1562000"));
    }

    @Test
    void returnAllOfUnpaidSlipLeavesOnlyFeeAsDebt() {
        // trả hết 2.750.000 trong 7 ngày, phí 10% → còn nợ đúng 275.000 tiền phí
        SalesReturnResponse r = service.create(req(1, List.of(item(plainItem, 5, null),
                new SalesReturnRequest.ReturnLine(serialItem, 2, serials, null)), null));
        r = service.complete(r.id());
        assertThat(r.refundAmount()).isEqualByComparingTo("0");
        assertThat(documents.findSlip(slip.id()).orElseThrow().outstanding()).isEqualByComparingTo("275000");
    }

    @Test
    void cannotReturnMoreThanSoldOrSameSerialTwiceUntilDraftCancelled() {
        SalesReturnResponse draft = service.create(req(1, List.of(item(plainItem, 4, null),
                new SalesReturnRequest.ReturnLine(serialItem, 1, List.of(serials.get(0)), null)), null));
        assertCode(() -> service.quote(req(1, List.of(item(plainItem, 2, null)), null)), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> service.quote(req(1, List.of(new SalesReturnRequest.ReturnLine(serialItem, 1,
                List.of(serials.get(0)), null)), null)), ErrorCode.VALIDATION_ERROR);
        service.cancel(draft.id());
        assertThat(service.quote(req(1, List.of(item(plainItem, 5, null)), null)).returnValue())
                .isEqualByComparingTo("550000");
    }

    @Test
    void parallelDraftsCannotReturnMoreThanSold() throws Exception {
        // 4 phiếu cùng lúc, mỗi phiếu trả 4 / 5 cái: chỉ 1 phiếu được lập, còn lại 400
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                results.add(pool.submit(() -> {
                    UserContextHolder.set(MANAGER);
                    try {
                        start.await();
                        service.create(req(1, List.of(item(plainItem, 4, null)), null));
                        return "OK";
                    } catch (BusinessException ex) {
                        return ex.getCode().name();
                    } finally {
                        UserContextHolder.clear();
                    }
                }));
            }
            start.countDown();
            List<String> codes = new ArrayList<>();
            for (Future<String> f : results) {
                codes.add(f.get(60, TimeUnit.SECONDS));
            }
            assertThat(codes).containsOnly("OK", ErrorCode.VALIDATION_ERROR.name());
            assertThat(codes).filteredOn("OK"::equals).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
        Integer returned = jdbc.queryForObject("""
                SELECT COALESCE(SUM(i.qty), 0) FROM sales_return_items i JOIN sales_returns r ON r.id = i.return_id
                 WHERE i.export_item_id = ? AND r.status <> 'CANCELLED'
                """, Integer.class, plainItem);
        assertThat(returned).isEqualTo(4);
    }

    @Test
    void exchangeHigherCreatesAndExportsNewSlip() {
        // trả 2 × 100.000 (220.000 gồm VAT), đổi 1 × SP 23 giá mặc định 500.000 (550.000) → đổi cao hơn, phí 0%
        SalesReturnResponse r = service.create(req(2, List.of(item(plainItem, 2, null)),
                List.of(new ExportSlipRequest.Line(OTHER, 1, null, null))));
        assertThat(r.returnType()).isEqualTo(SalesReturn.Type.EXCHANGE_HIGHER_EQUAL);
        assertThat(r.exchangeValue()).isEqualByComparingTo("550000");
        assertThat(r.feeAmount()).isEqualByComparingTo("0");
        assertThat(r.amountDue()).isEqualByComparingTo("330000");
        assertThat(r.refundAmount()).isEqualByComparingTo("0");
        Integer newSlip = r.newExportSlipId();
        assertThat(newSlip).isNotNull();
        assertThat(exportSlips.get(newSlip).warehouseId()).isEqualTo(2);
        assertThat(exportSlips.get(newSlip).stockReserved()).isTrue();

        paidInFull();
        r = service.complete(r.id());
        assertThat(exportSlips.get(newSlip).status()).isEqualTo(ExportSlip.Status.EXPORTED);
        verify(inventory).commit(anyString(), argThat(c -> c.refId().equals(newSlip) && c.movementType().equals("EXPORT")));
        // phiếu gốc đã thu đủ → 220.000 bù vào phiếu hàng đổi 550.000, khách còn nợ 330.000
        assertThat(r.amountDue()).isEqualByComparingTo("330000");
        assertThat(r.refundAmount()).isEqualByComparingTo("0");
        SalesDocumentDao.SlipRow ex = documents.findSlip(newSlip).orElseThrow();
        assertThat(ex.returnedCredit()).isEqualByComparingTo("220000");
        assertThat(ex.outstanding()).isEqualByComparingTo("330000");
        assertThat(documents.findSlip(slip.id()).orElseThrow().returnedCredit()).isEqualByComparingTo("0");
    }

    @Test
    void exchangeLowerRefundsDifferenceMinusFee() {
        // đổi 1 × SP 23 giá 100.000 (110.000) < 220.000 → đổi thấp hơn 5%: 220.000 − 11.000 − 110.000 = 99.000
        SalesReturnResponse q = service.quote(req(2, List.of(item(plainItem, 2, null)),
                List.of(new ExportSlipRequest.Line(OTHER, 1, new BigDecimal("100000"), null))));
        assertThat(q.returnType()).isEqualTo(SalesReturn.Type.EXCHANGE_LOWER);
        assertThat(q.feeAmount()).isEqualByComparingTo("11000");
        assertThat(q.refundAmount()).isEqualByComparingTo("99000");

        // phiếu gốc đã thu đủ: 209.000 bù hết phiếu hàng đổi 110.000 (PAID), dư 99.000 là tiền hoàn thật
        SalesReturnResponse r = service.create(req(2, List.of(item(plainItem, 2, null)),
                List.of(new ExportSlipRequest.Line(OTHER, 1, new BigDecimal("100000"), null))));
        paidInFull();
        r = service.complete(r.id());
        assertThat(r.refundAmount()).isEqualByComparingTo("99000");
        assertThat(r.amountDue()).isEqualByComparingTo("0");
        SalesDocumentDao.SlipRow ex = documents.findSlip(r.newExportSlipId()).orElseThrow();
        assertThat(ex.outstanding()).isEqualByComparingTo("0");
        assertThat(ex.paymentStatus()).isEqualTo("PAID");
    }

    @Test
    void afterReturnCustomerRefundGoesThroughSalesReturnNotOriginalSlip() {
        // phiếu gốc đã thu đủ 2.750.000, trả 2 × SP 21: hoàn thật 198.000 theo phiếu đổi trả, returned_credit = 0
        paidInFull();
        SalesReturnResponse r = service.complete(service.create(req(2, List.of(item(plainItem, 2, null)), null)).id());
        assertThat(r.refundAmount()).isEqualByComparingTo("198000");

        // hoàn ở phiếu gốc → 400 (nếu cho thì paid_amount giảm, phiếu gốc hiện nợ ảo 198.000)
        assertCode(() -> payments.create(new PaymentRequest(Payment.RefType.EXPORT_SLIP, slip.id(),
                Payment.Direction.OUT, new BigDecimal("198000"), Payment.Method.CASH, null, null, null)),
                ErrorCode.VALIDATION_ERROR);
        SalesDocumentDao.SlipRow orig = documents.findSlip(slip.id()).orElseThrow();
        assertThat(orig.paidAmount()).isEqualByComparingTo("2750000");
        assertThat(orig.outstanding()).isEqualByComparingTo("0");

        payments.create(new PaymentRequest(Payment.RefType.SALES_RETURN, r.id(), Payment.Direction.OUT,
                new BigDecimal("198000"), Payment.Method.CASH, null, null, null));
        assertThat(documents.findSlip(slip.id()).orElseThrow().outstanding()).isEqualByComparingTo("0");
    }

    @Test
    void failedCompletionAfterStockChangeIsCompletingOnlyRetryable() {
        SalesReturnResponse r = service.create(req(2, List.of(item(plainItem, 1, null)),
                List.of(new ExportSlipRequest.Line(OTHER, 1, null, null))));
        Integer id = r.id();
        Integer newSlip = r.newExportSlipId();
        // phiếu hàng đổi chỉ sửa / tách / hủy qua phiếu đổi trả
        assertCode(() -> exportSlips.cancel(newSlip), ErrorCode.CONFLICT);

        // xuất hàng đổi xong (inventory đã trừ tồn) rồi nhận hàng trả hết thời gian chờ → rollback, COMPLETING
        when(inventory.returnIn(anyString(), any())).thenThrow(new RuntimeException("Read timed out"));
        assertCode(() -> service.complete(id), ErrorCode.SERVICE_UNAVAILABLE);
        assertThat(service.get(id).status()).isEqualTo(SalesReturn.Status.COMPLETING);
        assertThat(exportSlips.get(newSlip).status()).isNotEqualTo(ExportSlip.Status.EXPORTED);
        assertCode(() -> service.cancel(id), ErrorCode.CONFLICT);
        assertCode(() -> exportSlips.cancel(newSlip), ErrorCode.CONFLICT);

        // hoàn tất lại: cùng khóa xuất / nhận hàng (inventory trả kết quả cũ, không trừ / cộng 2 lần)
        org.mockito.Mockito.doReturn(ok()).when(inventory).returnIn(anyString(), any());
        r = service.complete(id);
        assertThat(r.status()).isEqualTo(SalesReturn.Status.COMPLETED);
        assertThat(exportSlips.get(newSlip).status()).isEqualTo(ExportSlip.Status.EXPORTED);
        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        verify(inventory, org.mockito.Mockito.times(2)).commit(keys.capture(),
                argThat(c -> c != null && c.refId().equals(newSlip)));
        assertThat(keys.getAllValues()).allMatch(k -> k.matches("EXPORT_SLIP:" + newSlip + ":\\d+:export"))
                .containsOnly(keys.getAllValues().get(0));
        verify(inventory, org.mockito.Mockito.times(2)).returnIn(matches("SALES_RETURN:" + id + ":\\d+"), any());
    }

    @Test
    void businessErrorBeforeStockChangeKeepsDraft() {
        SalesReturnResponse r = service.create(req(2, List.of(item(plainItem, 1, null)), null));
        when(inventory.returnIn(anyString(), any())).thenThrow(new BusinessException(ErrorCode.CONFLICT, "Serial lệch"));
        assertCode(() -> service.complete(r.id()), ErrorCode.CONFLICT);
        assertThat(service.get(r.id()).status()).isEqualTo(SalesReturn.Status.DRAFT);
        assertThat(service.cancel(r.id()).status()).isEqualTo(SalesReturn.Status.CANCELLED);
    }

    @Test
    void cancelDraftCancelsExchangeSlip() {
        SalesReturnResponse r = service.create(req(2, List.of(item(plainItem, 1, null)),
                List.of(new ExportSlipRequest.Line(OTHER, 1, null, null))));
        service.cancel(r.id());
        assertThat(exportSlips.get(r.newExportSlipId()).status()).isEqualTo(ExportSlip.Status.CANCELLED);
        verify(inventory, never()).returnIn(anyString(), any());
    }

    @Test
    void exchangeShortageIs409AndNothingSaved() {
        long before = returns.count();
        when(inventory.reserve(anyString(), argThat(req -> req != null && req.warehouseId() == 2)))
                .thenThrow(new BusinessException(ErrorCode.STOCK_NOT_ENOUGH));
        when(inventory.check(any())).thenReturn(JSON.createObjectNode().set("data", JSON.createObjectNode()
                .set("lines", JSON.createArrayNode().add(JSON.createObjectNode().put("productId", OTHER)
                        .put("requested", 1).put("available", 0).put("shortage", 1)))));
        assertCode(() -> service.create(req(2, List.of(item(plainItem, 1, null)),
                List.of(new ExportSlipRequest.Line(OTHER, 1, null, null)))), ErrorCode.STOCK_NOT_ENOUGH);
        assertThat(returns.count()).isEqualTo(before);
    }

    @Test
    void feeTierByDaysAndExpiry() {
        exportedDaysAgo(20);
        assertThat(service.quote(req(1, List.of(item(plainItem, 1, null)), null)).feeRate()).isEqualByComparingTo("20");
        exportedDaysAgo(31);
        assertCode(() -> service.quote(req(1, List.of(item(plainItem, 1, null)), null)), ErrorCode.CONFLICT);
    }

    @Test
    void clientErrorsAre4xx() {
        assertCode(() -> service.quote(new SalesReturnRequest(999999, 1, null, List.of(item(plainItem, 1, null)), null)),
                ErrorCode.NOT_FOUND);
        assertCode(() -> service.quote(req(1, List.of(item(-1L, 1, null)), null)), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> service.quote(req(1, List.of(item(plainItem, 1, null), item(plainItem, 1, null)), null)),
                ErrorCode.VALIDATION_ERROR);
        assertCode(() -> service.quote(req(1, List.of(item(plainItem, 1, List.of("X"))), null)),
                ErrorCode.VALIDATION_ERROR);
        assertCode(() -> service.quote(req(1, List.of(new SalesReturnRequest.ReturnLine(serialItem, 1, List.of("LA"), null)),
                null)), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> service.quote(req(1, List.of(item(plainItem, 1, null)),
                List.of(new ExportSlipRequest.Line(999, 1, null, null)))), ErrorCode.VALIDATION_ERROR);
        assertCode(() -> service.get(999999), ErrorCode.NOT_FOUND);

        ExportSlipResponse pending = exportSlips.create(new ExportSlipRequest(1, ExportSlip.ExportType.SALE, 5, null,
                null, null, null, null, null, null, List.of(new ExportSlipRequest.Line(PLAIN, 1, null, null))));
        assertCode(() -> service.quote(new SalesReturnRequest(pending.id(), 1, null,
                List.of(item(pending.lines().get(0).id(), 1, null)), null)), ErrorCode.CONFLICT);

        UserContextHolder.set(new UserContext(9L, "kho1", Set.of("STOREKEEPER"), Set.of(1L), false, null));
        assertCode(() -> service.create(req(2, List.of(item(plainItem, 1, null)), null)), ErrorCode.WAREHOUSE_FORBIDDEN);
    }

    // ------------------------------------------------------------------ tiện ích

    private void paidInFull() {
        jdbc.update("UPDATE export_slips SET paid_amount = total_amount, payment_status = 'PAID' WHERE id = ?", slip.id());
    }

    private void exportedDaysAgo(int days) {
        jdbc.update("UPDATE export_slips SET export_date = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusDays(days)), slip.id());
    }

    private SalesReturnRequest req(int warehouseId, List<SalesReturnRequest.ReturnLine> items,
            List<ExportSlipRequest.Line> exchange) {
        return new SalesReturnRequest(slip.id(), warehouseId, "Khách đổi ý", items, exchange);
    }

    private static SalesReturnRequest.ReturnLine item(Long exportItemId, int qty, List<String> serials) {
        return new SalesReturnRequest.ReturnLine(exportItemId, qty, serials, null);
    }

    private static JsonNode products(CatalogClient.ProductIds req) {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode list = root.putObject("data").putArray("products");
        for (Integer id : req.ids()) {
            if (id != PLAIN && id != SERIAL && id != OTHER) {
                continue;
            }
            list.addObject().put("id", id).put("code", "SP" + id).put("name", "Sản phẩm " + id).put("unit", "cái")
                    .put("hasSerial", id == SERIAL).put("defaultPriceOut", id == OTHER ? 500000 : 100000)
                    .put("deleted", false);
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
