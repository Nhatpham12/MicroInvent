package com.microinvent.sales.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.microinvent.common.alert.AlertCandidate;
import com.microinvent.sales.config.SalesTime;
import com.microinvent.sales.repository.SalesDocumentDao;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Cảnh báo từ sales-service cho report-service (T35): phiếu bán quá hạn thanh toán (cùng quy tắc với
 * GET /debts/overdue) và phiếu xuất chờ xác nhận lâu. Không lọc theo người dùng – report-service gửi theo kho.
 */
@Service
public class SalesAlertService {

    static final List<String> DEBT_ROLES = List.of("ACCOUNTANT", "MANAGER", "SALES");
    static final List<String> APPROVER_ROLES = List.of("ADMIN", "MANAGER", "STOREKEEPER");

    private final SalesDocumentDao documents;
    private final Clock clock;

    @Autowired
    public SalesAlertService(SalesDocumentDao documents) {
        this(documents, Clock.system(SalesTime.ZONE));
    }

    SalesAlertService(SalesDocumentDao documents, Clock clock) {
        this.documents = documents;
        this.clock = clock;
    }

    public List<AlertCandidate> collect(int debtOverdueDays, int pendingHours) {
        LocalDate today = LocalDate.now(clock);
        List<AlertCandidate> out = new ArrayList<>();
        for (SalesDocumentDao.SlipRow s : documents.unpaidSaleSlips(null, null, null)) {
            LocalDate due = DebtService.dueDate(s, debtOverdueDays);
            if (due == null || !DebtService.isOverdue(s, due, today)) {
                continue;
            }
            JsonNode c = s.customer();
            String name = s.customerId() == null ? DebtService.RETAIL_NAME : DebtService.text(c, "name");
            long days = Math.max(0, ChronoUnit.DAYS.between(due, today));
            out.add(new AlertCandidate("DEBT_OVERDUE", s.warehouseId(), "EXPORT_SLIP", s.id(), null,
                    "Công nợ quá hạn: " + s.code() + (name == null ? "" : " – " + name),
                    "Còn nợ " + money(s.outstanding()) + " đ, hạn " + due + (days > 0 ? " (quá " + days + " ngày)" : "")
                            + ".",
                    DEBT_ROLES));
        }
        for (SalesDocumentDao.PendingSlipRow p : documents.pendingSlips(pendingHours)) {
            out.add(new AlertCandidate("APPROVAL_PENDING", p.warehouseId(), "EXPORT_SLIP", p.id(), null,
                    "Phiếu xuất chờ xác nhận: " + p.code(),
                    "Phiếu xuất " + p.code() + " chờ xác nhận quá " + pendingHours + " giờ.", APPROVER_ROLES));
        }
        return out;
    }

    static String money(BigDecimal v) {
        DecimalFormat f = new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(Locale.of("vi", "VN")));
        return f.format(v.setScale(0, RoundingMode.HALF_UP));
    }
}
