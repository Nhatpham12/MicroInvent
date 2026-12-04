package com.microinvent.sales.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.sales.client.StockLookupClient;
import com.microinvent.sales.repository.SalesDocumentDao;
import com.microinvent.sales.web.dto.WarrantyLookupResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WarrantyServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-28T03:00:00Z"),
            ZoneId.of("Asia/Ho_Chi_Minh"));
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private SalesDocumentDao documents;
    private StockLookupClient stock;
    private WarrantyService service;

    @BeforeEach
    void setUp() {
        documents = mock(SalesDocumentDao.class);
        stock = mock(StockLookupClient.class);
        service = new WarrantyService(documents, stock, CLOCK);
    }

    private static SalesDocumentDao.WarrantyRow row(LocalDate until, List<String> serials) {
        return new SalesDocumentDao.WarrantyRow(5, "PXK-2026-0005", 1, 3,
                MAPPER.valueToTree(Map.of("code", "KH03", "name", "Cty C", "phone", "0123")),
                LocalDateTime.of(2026, 1, 10, 9, 0), 8, MAPPER.valueToTree(Map.of("code", "LAP01", "name", "Laptop")),
                serials.size(), MAPPER.valueToTree(serials), until == null ? null : 12, until);
    }

    @Test
    void serialLookupReturnsSaleAndCurrentLocation() {
        when(documents.soldLinesBySerial("SN1")).thenReturn(List.of(row(LocalDate.of(2027, 1, 10),
                List.of("SN1", "SN2"))));
        JsonNode inv = MAPPER.valueToTree(Map.of("data", Map.of("serial", "SN1", "status", "SOLD",
                "lastWarehouseId", 1)));
        when(stock.bySerial("SN1")).thenReturn(inv);

        WarrantyLookupResponse r = service.lookup(" SN1 ", null);

        assertThat(r.serial()).isEqualTo("SN1");
        WarrantyLookupResponse.Sale s = r.sales().get(0);
        assertThat(s.inWarranty()).isTrue();
        assertThat(s.daysLeft()).isEqualTo(43);
        assertThat(s.serials()).containsExactly("SN1");
        assertThat(s.customerName()).isEqualTo("Cty C");
        assertThat(s.productCode()).isEqualTo("LAP01");
        assertThat(r.current().found()).isTrue();
        assertThat(r.current().status()).isEqualTo("SOLD");
        assertThat(r.current().warehouseId()).isNull();
        assertThat(r.current().lastWarehouseId()).isEqualTo(1);
    }

    @Test
    void expiredAndNoWarrantyAndInventoryFailures() {
        when(documents.soldLinesBySerial("SN9")).thenReturn(List.of(row(LocalDate.of(2026, 11, 27), List.of("SN9")),
                row(null, List.of("SN9"))));
        when(stock.bySerial("SN9")).thenThrow(new BusinessException(ErrorCode.NOT_FOUND));

        WarrantyLookupResponse r = service.lookup("SN9", null);
        assertThat(r.sales().get(0).inWarranty()).isFalse();
        assertThat(r.sales().get(0).daysLeft()).isEqualTo(-1);
        assertThat(r.sales().get(1).inWarranty()).isNull();
        assertThat(r.current()).isEqualTo(WarrantyLookupResponse.CurrentLocation.NOT_FOUND);

        doThrow(new BusinessException(ErrorCode.SERVICE_UNAVAILABLE)).when(stock).bySerial("SN9");
        assertThat(service.lookup("SN9", null).current().available()).isFalse();
    }

    @Test
    void productCodeLookupSkipsInventoryAndNeedsExactlyOneParam() {
        when(documents.soldLinesByProductCode("LAP01", WarrantyService.PRODUCT_LIMIT))
                .thenReturn(List.of(row(LocalDate.of(2027, 1, 10), List.of("SN1", "SN2"))));

        WarrantyLookupResponse r = service.lookup(null, "LAP01");
        assertThat(r.current()).isNull();
        assertThat(r.sales().get(0).serials()).containsExactly("SN1", "SN2");
        verifyNoInteractions(stock);

        assertThatThrownBy(() -> service.lookup(null, " ")).extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThatThrownBy(() -> service.lookup("SN1", "LAP01")).extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void serialWithPathCharactersStillSearchesSalesButSkipsInventory() {
        when(documents.soldLinesBySerial("A/B")).thenReturn(List.of());

        WarrantyLookupResponse r = service.lookup("A/B", null);

        assertThat(r.current().available()).isFalse();
        org.mockito.Mockito.verifyNoInteractions(stock);
        assertThatThrownBy(() -> service.lookup("x".repeat(256), null))
                .extracting(e -> ((BusinessException) e).getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
    }
}
