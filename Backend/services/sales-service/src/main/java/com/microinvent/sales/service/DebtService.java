package com.microinvent.sales.service;

import static com.microinvent.sales.service.PaymentService.checkAccess;
import static com.microinvent.sales.service.PaymentService.downstream;

import com.fasterxml.jackson.databind.JsonNode;
import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.PageResponse;
import com.microinvent.sales.client.ProcurementClient;
import com.microinvent.sales.config.SalesTime;
import com.microinvent.sales.domain.Payment;
import com.microinvent.sales.repository.PaymentRepository;
import com.microinvent.sales.repository.SalesDocumentDao;
import com.microinvent.sales.web.dto.CustomerDebtResponse;
import com.microinvent.sales.web.dto.OverdueDebtResponse;
import com.microinvent.sales.web.dto.SupplierDebtResponse;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Công nợ (SRS 3.7.4, T34 – API #56–58). Phải thu: phiếu bán đã xuất còn nợ (thuê/mượn cộng thêm khi có
 * rental-service, W7). Phải trả: phiếu nhập NCC đã xác nhận (procurement) trừ số đã trả theo sổ payments.
 * Người không xem mọi kho chỉ thấy chứng từ của kho được gán. Phiếu khách lẻ (không có customer_id) gộp vào một
 * nhóm customerId = null. Số ngày quá hạn mặc định lấy từ cấu hình DEBT_OVERDUE_DAYS (identity-service).
 * Không mở transaction: các câu đọc tự chạy, gọi procurement (Feign) không giữ kết nối DB.
 */
@Service
public class DebtService {

    /** Nhóm công nợ của các phiếu bán không gắn khách hàng (customer_id null). */
    static final String RETAIL_NAME = "Khách lẻ";

    private final SalesDocumentDao documents;
    private final PaymentRepository payments;
    private final ProcurementClient procurement;
    private final SettingsProvider settings;
    private final Clock clock;

    @Autowired
    public DebtService(SalesDocumentDao documents, PaymentRepository payments, ProcurementClient procurement,
            SettingsProvider settings) {
        this(documents, payments, procurement, settings, Clock.system(SalesTime.ZONE));
    }

    DebtService(SalesDocumentDao documents, PaymentRepository payments, ProcurementClient procurement,
            SettingsProvider settings, Clock clock) {
        this.documents = documents;
        this.payments = payments;
        this.procurement = procurement;
        this.settings = settings;
        this.clock = clock;
    }

    /** overdueDays của request, bỏ trống = cấu hình DEBT_OVERDUE_DAYS. */
    int overdueDays(Integer requested) {
        return requested != null ? requested : settings.debtOverdueDays();
    }

    // ------------------------------------------------------------------ phải thu khách

    public PageResponse<CustomerDebtResponse> customers(Integer warehouseId, Integer customerId, String q,
            boolean overdueOnly, Integer overdueDaysParam, int page, int size) {
        LocalDate today = LocalDate.now(clock);
        int overdueDays = overdueDays(overdueDaysParam);
        // LinkedHashMap nhận khóa null (khách lẻ); Collectors.groupingBy thì không.
        Map<Integer, List<SalesDocumentDao.SlipRow>> byCustomer = new LinkedHashMap<>();
        for (SalesDocumentDao.SlipRow s : unpaidSlips(warehouseId, customerId)) {
            byCustomer.computeIfAbsent(s.customerId(), k -> new ArrayList<>()).add(s);
        }
        String keyword = StringUtils.hasText(q) ? q.trim().toLowerCase(Locale.ROOT) : null;
        List<CustomerDebtResponse> result = new ArrayList<>();
        for (List<SalesDocumentDao.SlipRow> rows : byCustomer.values()) {
            CustomerDebtResponse d = customerDebt(rows, today, overdueDays);
            if (keyword != null && !matches(keyword, d.customerCode(), d.customerName(), d.phone())) {
                continue;
            }
            if (overdueOnly && d.overdueSlipCount() == 0) {
                continue;
            }
            result.add(d);
        }
        result.sort(Comparator.comparing(CustomerDebtResponse::outstanding).reversed()
                .thenComparing(CustomerDebtResponse::customerId, Comparator.nullsLast(Comparator.naturalOrder())));
        return page(result, page, size);
    }

    /** Phiếu bán quá hạn thanh toán (#57), quá hạn lâu nhất trước. */
    public PageResponse<OverdueDebtResponse> overdue(Integer warehouseId, Integer customerId,
            Integer overdueDaysParam, int page, int size) {
        return page(overdueRows(unpaidSlips(warehouseId, customerId), LocalDate.now(clock),
                overdueDays(overdueDaysParam)), page, size);
    }

    private static List<OverdueDebtResponse> overdueRows(List<SalesDocumentDao.SlipRow> slips, LocalDate today,
            int overdueDays) {
        List<OverdueDebtResponse> result = new ArrayList<>();
        for (SalesDocumentDao.SlipRow s : slips) {
            LocalDate due = dueDate(s, overdueDays);
            if (due == null || !isOverdue(s, due, today)) {
                continue;
            }
            JsonNode c = s.customer();
            boolean retail = s.customerId() == null; // cùng cách hiển thị với /debts/customers
            result.add(new OverdueDebtResponse(s.id(), s.code(), s.warehouseId(), s.customerId(),
                    retail ? null : text(c, "code"), retail ? RETAIL_NAME : text(c, "name"),
                    retail ? null : text(c, "phone"), s.exportDate(), due,
                    ChronoUnit.DAYS.between(s.exportDate().toLocalDate(), today),
                    Math.max(0, ChronoUnit.DAYS.between(due, today)), s.totalAmount(), s.paidAmount(),
                    s.outstanding()));
        }
        result.sort(Comparator.comparingLong(OverdueDebtResponse::daysOverdue).reversed()
                .thenComparing(OverdueDebtResponse::slipId));
        return result;
    }

    /**
     * Tổng hợp phải thu cho báo cáo công nợ (report-service, API #67): tổng các phiếu bán còn nợ trong phạm vi kho,
     * khách nợ nhiều nhất và phiếu quá hạn lâu nhất (mỗi danh sách tối đa {@code limit}).
     *
     * @param scope kho được xem (null = mọi kho) – report-service đã tính theo người xem
     */
    public ReceivableSummary receivableSummary(Collection<Integer> scope, Integer overdueDaysParam, int limit) {
        LocalDate today = LocalDate.now(clock);
        int overdueDays = overdueDays(overdueDaysParam);
        List<SalesDocumentDao.SlipRow> slips = documents.unpaidSaleSlips(scope, null, null);
        Map<Integer, List<SalesDocumentDao.SlipRow>> byCustomer = new LinkedHashMap<>();
        for (SalesDocumentDao.SlipRow s : slips) {
            byCustomer.computeIfAbsent(s.customerId(), k -> new ArrayList<>()).add(s);
        }
        List<CustomerDebtResponse> customers = new ArrayList<>();
        for (List<SalesDocumentDao.SlipRow> rows : byCustomer.values()) {
            customers.add(customerDebt(rows, today, overdueDays));
        }
        customers.sort(Comparator.comparing(CustomerDebtResponse::outstanding).reversed()
                .thenComparing(CustomerDebtResponse::customerId, Comparator.nullsLast(Comparator.naturalOrder())));
        List<OverdueDebtResponse> overdue = overdueRows(slips, today, overdueDays);
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal paid = BigDecimal.ZERO;
        BigDecimal outstanding = BigDecimal.ZERO;
        BigDecimal deposit = BigDecimal.ZERO;
        BigDecimal net = BigDecimal.ZERO;
        BigDecimal overdueAmount = BigDecimal.ZERO;
        int overdueCustomers = 0;
        for (CustomerDebtResponse c : customers) {
            total = total.add(c.totalAmount());
            paid = paid.add(c.paidAmount());
            outstanding = outstanding.add(c.outstanding());
            deposit = deposit.add(c.depositRemaining());
            net = net.add(c.netOutstanding());
            overdueAmount = overdueAmount.add(c.overdueAmount());
            if (c.overdueSlipCount() > 0) {
                overdueCustomers++;
            }
        }
        return new ReceivableSummary(overdueDays, customers.size(), slips.size(), total, paid, outstanding, deposit,
                net, overdueAmount, overdue.size(), overdueCustomers,
                customers.subList(0, Math.min(limit, customers.size())),
                overdue.subList(0, Math.min(limit, overdue.size())));
    }

    /** @param netOutstanding còn phải thu sau khi trừ hết tiền cọc còn lại */
    public record ReceivableSummary(int overdueDays, int customerCount, int slipCount, BigDecimal totalAmount,
            BigDecimal paidAmount, BigDecimal outstanding, BigDecimal depositRemaining, BigDecimal netOutstanding,
            BigDecimal overdueAmount, int overdueSlipCount, int overdueCustomerCount,
            List<CustomerDebtResponse> topCustomers, List<OverdueDebtResponse> overdueSlips) {
    }

    private List<SalesDocumentDao.SlipRow> unpaidSlips(Integer warehouseId, Integer customerId) {
        UserContext user = UserContextHolder.get();
        if (warehouseId != null) {
            checkAccess(warehouseId);
        }
        Collection<Integer> scope = user.allWarehouses() ? null
                : user.warehouseIds().stream().map(Long::intValue).toList();
        return documents.unpaidSaleSlips(scope, warehouseId, customerId);
    }

    static CustomerDebtResponse customerDebt(List<SalesDocumentDao.SlipRow> rows, LocalDate today, int overdueDays) {
        SalesDocumentDao.SlipRow first = rows.get(0);
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal paid = BigDecimal.ZERO;
        BigDecimal outstanding = BigDecimal.ZERO;
        BigDecimal deposit = BigDecimal.ZERO;
        BigDecimal overdue = BigDecimal.ZERO;
        int overdueCount = 0;
        LocalDate oldest = null;
        JsonNode customer = first.customer();
        for (SalesDocumentDao.SlipRow s : rows) {
            total = total.add(s.totalAmount());
            paid = paid.add(s.paidAmount());
            outstanding = outstanding.add(s.outstanding());
            deposit = deposit.add(s.depositRemaining());
            LocalDate due = dueDate(s, overdueDays);
            if (due != null && isOverdue(s, due, today)) {
                overdue = overdue.add(s.outstanding());
                overdueCount++;
            }
            if (s.exportDate() != null) {
                LocalDate d = s.exportDate().toLocalDate();
                oldest = oldest == null || d.isBefore(oldest) ? d : oldest;
            }
            // snapshot mới nhất (phiếu sau cùng) phản ánh tên / SĐT hiện tại của khách tốt hơn
            if (s.customer() != null && !s.customer().isNull()) {
                customer = s.customer();
            }
        }
        boolean retail = first.customerId() == null;
        return new CustomerDebtResponse(first.customerId(), retail ? null : text(customer, "code"),
                retail ? RETAIL_NAME : text(customer, "name"), retail ? null : text(customer, "phone"), rows.size(), total, paid, outstanding, deposit,
                outstanding.subtract(deposit).max(BigDecimal.ZERO), overdue, overdueCount, oldest);
    }

    /** Hạn thanh toán: ghi trên phiếu, không có thì ngày xuất + overdueDays. */
    static LocalDate dueDate(SalesDocumentDao.SlipRow s, int overdueDays) {
        if (s.dueDate() != null) {
            return s.dueDate();
        }
        return s.exportDate() == null ? null : s.exportDate().toLocalDate().plusDays(overdueDays);
    }

    /** Quá hạn khi đã qua ngày hạn ghi trên phiếu; không ghi hạn thì nợ từ overdueDays ngày trở lên (≥ 30 ngày). */
    static boolean isOverdue(SalesDocumentDao.SlipRow s, LocalDate due, LocalDate today) {
        return s.dueDate() != null ? today.isAfter(due) : !today.isBefore(due);
    }

    // ------------------------------------------------------------------ phải trả NCC

    public PageResponse<SupplierDebtResponse> suppliers(Integer warehouseId, Integer supplierId, String q, int page,
            int size) {
        UserContext user = UserContextHolder.get();
        if (warehouseId != null) {
            checkAccess(warehouseId);
        }
        List<ProcurementClient.ReceiptInfo> receipts = downstream(() -> procurement.payables(supplierId,
                warehouseId)).data();
        if (receipts == null) {
            receipts = List.of();
        }
        receipts = receipts.stream()
                .filter(r -> r.supplierId() != null && user.canAccessWarehouse(r.warehouseId().longValue()))
                .toList();
        Map<Integer, BigDecimal> paidByReceipt = new LinkedHashMap<>();
        if (!receipts.isEmpty()) {
            for (Payment p : payments.findByRefTypeAndRefIdIn(Payment.RefType.RECEIPT,
                    receipts.stream().map(ProcurementClient.ReceiptInfo::id).toList())) {
                paidByReceipt.merge(p.getRefId(), p.signedFor(Payment.Direction.OUT), BigDecimal::add);
            }
        }
        Map<Integer, List<SupplierDebtResponse.Receipt>> lines = new LinkedHashMap<>();
        Map<Integer, ProcurementClient.ReceiptInfo> sample = new LinkedHashMap<>();
        for (ProcurementClient.ReceiptInfo r : receipts) {
            BigDecimal paid = paidByReceipt.getOrDefault(r.id(), BigDecimal.ZERO);
            BigDecimal outstanding = r.totalAmount().subtract(paid);
            if (outstanding.signum() <= 0) {
                continue;
            }
            lines.computeIfAbsent(r.supplierId(), k -> new ArrayList<>()).add(new SupplierDebtResponse.Receipt(
                    r.id(), r.code(), r.warehouseId(), r.receiptDate(), r.totalAmount(), paid, outstanding));
            sample.put(r.supplierId(), r);
        }
        String keyword = StringUtils.hasText(q) ? q.trim().toLowerCase(Locale.ROOT) : null;
        List<SupplierDebtResponse> result = new ArrayList<>();
        lines.forEach((id, list) -> {
            ProcurementClient.ReceiptInfo info = sample.get(id);
            if (keyword != null && !matches(keyword, info.supplierCode(), info.supplierName())) {
                return;
            }
            result.add(new SupplierDebtResponse(id, info.supplierCode(), info.supplierName(), list.size(),
                    sum(list, SupplierDebtResponse.Receipt::totalAmount),
                    sum(list, SupplierDebtResponse.Receipt::paidAmount),
                    sum(list, SupplierDebtResponse.Receipt::outstanding),
                    list.stream().map(SupplierDebtResponse.Receipt::receiptDate)
                            .filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null),
                    list));
        });
        result.sort(Comparator.comparing(SupplierDebtResponse::outstanding).reversed()
                .thenComparing(SupplierDebtResponse::supplierId));
        return page(result, page, size);
    }

    // ------------------------------------------------------------------ tiện ích

    private static BigDecimal sum(List<SupplierDebtResponse.Receipt> list,
            Function<SupplierDebtResponse.Receipt, BigDecimal> f) {
        return list.stream().map(f).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static boolean matches(String keyword, String... values) {
        for (String v : values) {
            if (v != null && v.toLowerCase(Locale.ROOT).contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    static String text(JsonNode node, String field) {
        return node == null || !node.hasNonNull(field) ? null : node.path(field).asText();
    }

    static <T> PageResponse<T> page(List<T> all, int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "page ≥ 0, size từ 1 đến 100");
        }
        int from = (int) Math.min((long) page * size, all.size());
        int to = Math.min(from + size, all.size());
        return PageResponse.of(new PageImpl<>(all.subList(from, to), PageRequest.of(page, size), all.size()));
    }
}
