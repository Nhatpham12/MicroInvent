package com.microinvent.sales.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.microinvent.common.alert.AlertCandidate;
import com.microinvent.sales.config.SalesTime;
import com.microinvent.sales.repository.SalesDocumentDao;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class SalesAlertServiceTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 10);
    SalesDocumentDao dao = mock(SalesDocumentDao.class);
    SalesAlertService service = new SalesAlertService(dao,
            Clock.fixed(TODAY.atTime(9, 0).atZone(SalesTime.ZONE).toInstant(), SalesTime.ZONE));

    static SalesDocumentDao.SlipRow slip(int id, Integer customerId, LocalDate exported, LocalDate due) {
        return new SalesDocumentDao.SlipRow(id, "PXK-" + id, "SALE", 2, customerId,
                new ObjectMapper().createObjectNode().put("name", "Cty A"), "EXPORTED", exported.atTime(10, 0),
                new BigDecimal("1500000"), BigDecimal.ZERO, new BigDecimal("250000.4"), "PARTIAL", due,
                BigDecimal.ZERO, exported.atTime(9, 0));
    }

    @Test
    void overdueDebtsAndPendingSlips() {
        when(dao.unpaidSaleSlips(null, null, null)).thenReturn(List.of(
                slip(1, 7, TODAY.minusDays(40), null),          // không ghi hạn, nợ 40 ngày ≥ 30 → quá hạn
                slip(2, 7, TODAY.minusDays(10), null),          // mới 10 ngày → chưa
                slip(3, null, TODAY.minusDays(5), TODAY.minusDays(1)), // qua hạn ghi trên phiếu
                slip(4, 7, TODAY.minusDays(5), TODAY)));        // đúng hạn hôm nay → chưa
        when(dao.pendingSlips(24)).thenReturn(List.of(
                new SalesDocumentDao.PendingSlipRow(9, "PXK-9", 3, LocalDateTime.of(2026, 12, 8, 8, 0))));

        List<AlertCandidate> out = service.collect(30, 24);

        assertThat(out).extracting(AlertCandidate::type, AlertCandidate::refId, AlertCandidate::warehouseId)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("DEBT_OVERDUE", 1, 2),
                        org.assertj.core.groups.Tuple.tuple("DEBT_OVERDUE", 3, 2),
                        org.assertj.core.groups.Tuple.tuple("APPROVAL_PENDING", 9, 3));
        assertThat(out.get(0).title()).isEqualTo("Công nợ quá hạn: PXK-1 – Cty A");
        assertThat(out.get(0).message()).isEqualTo("Còn nợ 1.250.000 đ, hạn 2026-11-30 (quá 10 ngày).");
        assertThat(out.get(1).title()).endsWith("Khách lẻ");
        assertThat(out.get(0).roles()).contains("ACCOUNTANT");
    }
}
