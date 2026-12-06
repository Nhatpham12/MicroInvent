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
}
