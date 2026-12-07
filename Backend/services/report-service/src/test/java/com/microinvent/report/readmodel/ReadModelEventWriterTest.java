package com.microinvent.report.readmodel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.common.event.DomainEvent;
import com.microinvent.report.client.CatalogClient;
import com.microinvent.report.client.ProductLookup;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

class ReadModelEventWriterTest {

    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    ProductLookup products = mock(ProductLookup.class);
    ReadModelEventWriter writer = new ReadModelEventWriter(jdbc, products);

    @BeforeEach
    void freshEvent() {
        when(jdbc.update(contains("processed_events"), anyString())).thenReturn(1);
    }

    static DomainEvent exported(String type) {
        Map<String, Object> p = new HashMap<>();
        p.put("slipId", 12);
        p.put("exportType", type);
        p.put("warehouseId", 3);
        p.put("customerId", 7);
        p.put("salesUserId", 4);
        p.put("exportDate", "2026-11-30T16:20:05");
        p.put("lines", List.of(
                Map.of("productId", 5, "qty", 2, "unitPrice", 150000.5, "unitCost", "100000"),
                new HashMap<>(Map.of("productId", 5, "qty", 1, "unitPrice", 140000))));
        return new DomainEvent("e1", "export.exported", "tigernet", "12", Instant.now(), p);
    }

    @Test
    void saleSlipWritesOneFactPerLine() {
        Map<Integer, CatalogClient.Product> info = Map.of(5, new CatalogClient.Product(5, "SP05", "Chuột", 9));

        assertThat(writer.write(exported("SALE"), info)).isTrue();

        verify(jdbc).update(contains("INSERT INTO fact_sales"), eq(Date.valueOf(LocalDate.of(2026, 11, 30))),
                eq(3), eq(5), eq(9), eq(7), eq(4), eq(12), eq(1), eq(2), eq(new BigDecimal("300001.00")),
                eq(new BigDecimal("200000.00")));
        verify(jdbc).update(contains("INSERT INTO fact_sales"), eq(Date.valueOf(LocalDate.of(2026, 11, 30))),
                eq(3), eq(5), eq(9), eq(7), eq(4), eq(12), eq(2), eq(1), eq(new BigDecimal("140000.00")),
                eq(new BigDecimal("0.00")));
    }

    @Test
    void nonSaleExportIsNotRevenue() {
        assertThat(writer.write(exported("DAMAGED"), Map.of())).isTrue();
        verify(jdbc, never()).update(contains("fact_sales"), any(Object[].class));
    }

    @Test
    void duplicateEventIsSkipped() {
        when(jdbc.update(contains("processed_events"), anyString())).thenThrow(new DuplicateKeyException("dup"));
        assertThat(writer.write(exported("SALE"), Map.of())).isFalse();
        verify(jdbc, never()).update(contains("fact_sales"), any(Object[].class));
    }

    @Test
    void processedEventsDoesNotUseInsertIgnore() {
        writer.write(exported("SALE"), Map.of());
        verify(jdbc).update("INSERT INTO processed_events (event_id) VALUES (?)", "e1");
    }

    @Test
    void wrongNumbersGoToDlqInsteadOfBeingWritten() {
        for (Object qty : List.of(3_000_000_000L, 1.5, "abc", 0, -2)) {
            DomainEvent e = exported("SALE");
            e.payload().put("lines", List.of(Map.of("productId", 5, "qty", qty, "unitPrice", 1000)));
            assertThatThrownBy(() -> writer.write(e, Map.of())).as("qty=%s", qty)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        DomainEvent huge = exported("SALE");
        huge.payload().put("lines", List.of(Map.of("productId", 5, "qty", 1, "unitPrice", "1e400000000")));
        assertThatThrownBy(() -> writer.write(huge, Map.of())).isInstanceOf(IllegalArgumentException.class);
        verify(jdbc, never()).update(contains("fact_sales"), any(Object[].class));
    }

    @Test
    void tooLongEventIdIsRejectedNotTruncated() {
        DomainEvent e = exported("SALE");
        DomainEvent longId = new DomainEvent("x".repeat(101), e.eventType(), e.tenantId(), e.aggregateId(),
                e.occurredAt(), e.payload());
        assertThatThrownBy(() -> writer.write(longId, Map.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void brokenPayloadIsRejected() {
        DomainEvent e = exported("SALE");
        e.payload().remove("exportDate");
        assertThatThrownBy(() -> writer.write(e, Map.of())).isInstanceOf(IllegalArgumentException.class);
        e.payload().put("exportDate", "2026-11-30");
        e.payload().put("lines", "x");
        assertThatThrownBy(() -> writer.write(e, Map.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void receiptConfirmedStoresSupplierAndBackfillsMovements() {
        Map<String, Object> p = Map.of("receiptId", 8, "supplierId", 2, "warehouseId", 1,
                "receiptDate", "2026-11-29T09:00");
        writer.write(new DomainEvent("e2", "receipt.confirmed", "tigernet", "8", Instant.now(), p), Map.of());

        verify(jdbc).update(contains("INSERT INTO receipt_suppliers"), eq(8), eq(2), eq(1),
                eq(Date.valueOf(LocalDate.of(2026, 11, 29))));
        verify(jdbc).update(contains("UPDATE fact_stock_movements SET supplier_id"), eq(2), eq(8));
    }

    @Test
    void backfillFillsMissingGroupsFromCatalog() {
        when(jdbc.queryForList(contains("product_group_id IS NULL"), eq(Integer.class))).thenReturn(List.of(5, 6));
        when(products.find(List.of(5, 6))).thenReturn(Map.of(5, new CatalogClient.Product(5, "SP05", "Chuột", 9)));
        when(jdbc.update(contains("UPDATE fact_sales SET product_group_id"), eq(9), eq(5))).thenReturn(3);

        assertThat(writer.backfillProductGroups()).isEqualTo(3);
    }

    @Test
    void productLookupOnlyForExportEvents() {
        writer.lookupProducts(new DomainEvent("e3", "receipt.confirmed", "t", "1", Instant.now(), Map.of()));
        verify(products, never()).find(any());
        writer.lookupProducts(exported("SALE"));
        verify(products).find(List.of(5, 5));
    }

    @Test
    void rentalReturnWritesRentPerLineAndPenalty() {
        Map<String, Object> p = new HashMap<>();
        p.put("returnId", 21);
        p.put("contractId", 8);
        p.put("rentalType", "RENT");
        p.put("warehouseId", 1);
        p.put("returnWarehouseId", 2);
        p.put("returnDate", "2026-12-05");
        p.put("customerId", 7);
        p.put("salesUserId", 4);
        p.put("penaltyAmount", "60000");
        p.put("lines", List.of(Map.of("productId", 5, "qty", 2, "rentAmount", "200000"),
                Map.of("productId", 6, "qty", 1, "rentAmount", 0)));

        assertThat(writer.write(new DomainEvent("r1", "rental.returned", "tigernet", "21", Instant.now(), p),
                Map.of())).isTrue();

        Date day = Date.valueOf(LocalDate.of(2026, 12, 5));
        verify(jdbc).update(contains("INSERT INTO fact_sales"), eq(day), eq(1), eq(5), eq(null), eq(7), eq(4),
                eq("RENT"), eq(21), eq(1), eq(2), eq(new BigDecimal("200000.00")), eq(BigDecimal.ZERO));
        // phạt quá hạn: dòng thứ (số dòng + 1), SL 0, gắn sản phẩm dòng đầu; dòng 0 đồng không ghi
        verify(jdbc).update(contains("INSERT INTO fact_sales"), eq(day), eq(1), eq(5), eq(null), eq(7), eq(4),
                eq("RENT"), eq(21), eq(3), eq(0), eq(new BigDecimal("60000.00")), eq(BigDecimal.ZERO));
        verify(jdbc, never()).update(contains("INSERT INTO fact_sales"), any(), any(), eq(6), any(), any(),
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void loanReturnHasNoRevenue() {
        Map<String, Object> p = new HashMap<>();
        p.put("returnId", 22);
        p.put("rentalType", "LOAN");
        p.put("warehouseId", 1);
        p.put("returnDate", "2026-12-05");
        p.put("lines", List.of(Map.of("productId", 5, "qty", 2, "rentAmount", "200000")));

        writer.write(new DomainEvent("r2", "rental.returned", "tigernet", "22", Instant.now(), p), Map.of());

        verify(jdbc, never()).update(contains("INSERT INTO fact_sales"), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void salesReturnWritesNegativeRefundAndFee() {
        Map<String, Object> p = new HashMap<>();
        p.put("returnId", 31);
        p.put("exportSlipId", 12);
        p.put("warehouseId", 3);
        p.put("returnWarehouseId", 2);
        p.put("returnDate", "2026-12-06T09:00:00");
        p.put("customerId", 7);
        p.put("salesUserId", 4);
        p.put("feeAmount", "30000");
        p.put("lines", List.of(Map.of("productId", 5, "qty", 1, "unitPrice", "150000", "unitCost", "100000")));
        Map<Integer, CatalogClient.Product> info = Map.of(5, new CatalogClient.Product(5, "SP05", "Chuột", 9));

        writer.write(new DomainEvent("s1", "return.completed", "tigernet", "31", Instant.now(), p), info);

        Date day = Date.valueOf(LocalDate.of(2026, 12, 6));
        verify(jdbc).update(contains("INSERT INTO fact_sales"), eq(day), eq(3), eq(5), eq(9), eq(7), eq(4),
                eq("REFUND"), eq(31), eq(1), eq(-1), eq(new BigDecimal("-150000.00")),
                eq(new BigDecimal("-100000.00")));
        verify(jdbc).update(contains("INSERT INTO fact_sales"), eq(day), eq(3), eq(5), eq(9), eq(7), eq(4),
                eq("RETURN_FEE"), eq(31), eq(1), eq(0), eq(new BigDecimal("30000.00")), eq(BigDecimal.ZERO));
    }

    @Test
    void salesReturnWithoutDateGoesToDlq() {
        Map<String, Object> p = new HashMap<>();
        p.put("returnId", 32);
        p.put("returnWarehouseId", 2);
        assertThatThrownBy(() -> writer.write(new DomainEvent("s2", "return.completed", "tigernet", "32",
                Instant.now(), p), Map.of())).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("returnDate");
    }

    @Test
    void negativeNumbersInReturnEventsGoToDlq() {
        Map<String, Object> ret = new HashMap<>();
        ret.put("returnId", 33);
        ret.put("warehouseId", 3);
        ret.put("returnDate", "2026-12-06");
        ret.put("lines", List.of(Map.of("productId", 5, "qty", -5, "unitPrice", "200000")));
        assertThatThrownBy(() -> writer.write(new DomainEvent("s3", "return.completed", "tigernet", "33",
                Instant.now(), ret), Map.of())).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("qty");
        ret.put("lines", List.of(Map.of("productId", 5, "qty", 1, "unitPrice", "-200000")));
        assertThatThrownBy(() -> writer.write(new DomainEvent("s4", "return.completed", "tigernet", "33",
                Instant.now(), ret), Map.of())).hasMessageContaining("unitPrice");
        ret.put("lines", List.of(Map.of("productId", 5, "qty", 1, "unitPrice", "200000")));
        ret.put("feeAmount", "-1");
        assertThatThrownBy(() -> writer.write(new DomainEvent("s5", "return.completed", "tigernet", "33",
                Instant.now(), ret), Map.of())).hasMessageContaining("feeAmount");

        Map<String, Object> rent = new HashMap<>();
        rent.put("returnId", 23);
        rent.put("rentalType", "RENT");
        rent.put("warehouseId", 1);
        rent.put("returnDate", "2026-12-05");
        rent.put("lines", List.of(Map.of("productId", 5, "qty", 1, "rentAmount", "-100000")));
        assertThatThrownBy(() -> writer.write(new DomainEvent("r3", "rental.returned", "tigernet", "23",
                Instant.now(), rent), Map.of())).hasMessageContaining("rentAmount");
        rent.put("lines", List.of(Map.of("productId", 5, "qty", 1, "rentAmount", "100000")));
        rent.put("penaltyAmount", "-500000");
        assertThatThrownBy(() -> writer.write(new DomainEvent("r4", "rental.returned", "tigernet", "23",
                Instant.now(), rent), Map.of())).hasMessageContaining("penaltyAmount");
    }
}
