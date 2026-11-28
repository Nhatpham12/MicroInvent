package com.microinvent.sales.service;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.PageResponse;
import com.microinvent.sales.client.ProcurementClient;
import com.microinvent.sales.domain.Payment;
import com.microinvent.sales.repository.PaymentRepository;
import com.microinvent.sales.repository.SalesDocumentDao;
import com.microinvent.sales.web.dto.PaymentRequest;
import com.microinvent.sales.web.dto.PaymentResponse;
import com.microinvent.sales.web.dto.PaymentResult;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Pageable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

/**
 * Thanh toán (SRS 3.7.4, T34 – API #59, #60). Bảng payments là sổ thu/chi; số đã thu của phiếu bán ghi lại vào
 * export_slips.paid_amount trong cùng transaction (khóa dòng phiếu), số đã trả NCC đồng bộ sang procurement sau
 * commit. Thuê/mượn và đổi trả nối vào đây khi có phần đó (W7).
 */
@Service
@Transactional
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    /** Vai trò được chi tiền trả NCC (nhân viên bán chỉ thu tiền phiếu bán). */
    static final Set<String> RECEIPT_ROLES = Set.of("ADMIN", "MANAGER", "ACCOUNTANT");

    private final PaymentRepository payments;
    private final SalesDocumentDao documents;
    private final ProcurementClient procurement;
    private final Clock clock;

    @Autowired
    public PaymentService(PaymentRepository payments, SalesDocumentDao documents, ProcurementClient procurement) {
        this(payments, documents, procurement, Clock.systemDefaultZone());
    }

    PaymentService(PaymentRepository payments, SalesDocumentDao documents, ProcurementClient procurement,
            Clock clock) {
        this.payments = payments;
        this.documents = documents;
        this.procurement = procurement;
        this.clock = clock;
    }

    public PaymentResult create(PaymentRequest req) {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime paidAt = req.paidAt() == null ? now : req.paidAt();
        if (paidAt.isAfter(now.plusMinutes(5))) {
            throw invalid("paidAt", "Ngày thanh toán không được ở tương lai");
        }
        if (req.method() == Payment.Method.BANK_TRANSFER && !StringUtils.hasText(req.bankRef())) {
            throw invalid("bankRef", "Chuyển khoản cần mã giao dịch ngân hàng");
        }
        return switch (req.refType()) {
            case EXPORT_SLIP -> payExportSlip(req, paidAt);
            case RECEIPT -> payReceipt(req, paidAt);
            case RENTAL, SALES_RETURN -> throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "Chưa hỗ trợ thanh toán cho " + req.refType() + " (làm cùng phần thuê/mượn, đổi trả)");
        };
    }

    // ------------------------------------------------------------------ phiếu bán

    private PaymentResult payExportSlip(PaymentRequest req, LocalDateTime paidAt) {
        SalesDocumentDao.SlipRow slip = documents.lockSlip(req.refId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy phiếu xuất"));
        checkAccess(slip.warehouseId());
        if (!"SALE".equals(slip.exportType())) {
            throw new BusinessException(ErrorCode.CONFLICT, "Chỉ ghi thanh toán cho phiếu xuất bán");
        }
        if (!"CONFIRMED".equals(slip.status()) && !"EXPORTED".equals(slip.status())) {
            throw new BusinessException(ErrorCode.CONFLICT, "Phiếu xuất chưa xác nhận hoặc đã hủy, chưa thu tiền được");
        }
        BigDecimal amount = req.amount();
        BigDecimal outstanding = slip.outstanding();
        if (req.direction() == Payment.Direction.IN) {
            if (amount.compareTo(outstanding) > 0) {
                throw invalid("amount", "Số tiền vượt số còn phải thu (" + outstanding.toPlainString() + ")");
            }
            if (req.method() == Payment.Method.DEPOSIT_DEDUCT && amount.compareTo(slip.depositRemaining()) > 0) {
                throw invalid("amount", "Số tiền vượt tiền cọc còn lại (" + slip.depositRemaining().toPlainString()
                        + ")");
            }
        } else {
            if (req.method() == Payment.Method.DEPOSIT_DEDUCT) {
                throw invalid("method", "Hoàn tiền chỉ bằng tiền mặt hoặc chuyển khoản");
            }
            if (amount.compareTo(slip.paidAmount()) > 0) {
                throw invalid("amount", "Số tiền hoàn vượt số khách đã trả (" + slip.paidAmount().toPlainString()
                        + ")");
            }
        }
        Payment p = payments.saveAndFlush(newPayment(req, paidAt));
        BigDecimal paid = slip.paidAmount().add(p.signedFor(Payment.Direction.IN));
        String status = paymentStatus(slip.totalAmount(), paid);
        documents.updateSlipPayment(slip.id(), paid, status);
        BigDecimal depositUsed = req.method() == Payment.Method.DEPOSIT_DEDUCT ? amount : BigDecimal.ZERO;
        BigDecimal depositRemaining = slip.depositRemaining().subtract(depositUsed).max(BigDecimal.ZERO);
        return new PaymentResult(PaymentResponse.of(p), new PaymentResult.Document(Payment.RefType.EXPORT_SLIP,
                slip.id(), slip.code(), slip.warehouseId(), slip.totalAmount(), paid,
                slip.totalAmount().subtract(paid).max(BigDecimal.ZERO), status, depositRemaining));
    }

    // ------------------------------------------------------------------ phiếu nhập (trả NCC)

    private PaymentResult payReceipt(PaymentRequest req, LocalDateTime paidAt) {
        UserContext user = UserContextHolder.get();
        if (RECEIPT_ROLES.stream().noneMatch(user::hasRole)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ kế toán / quản lý được chi tiền trả NCC");
        }
        if (req.method() == Payment.Method.DEPOSIT_DEDUCT) {
            throw invalid("method", "Phiếu nhập không có tiền cọc");
        }
        ProcurementClient.ReceiptInfo receipt = downstream(() -> procurement.info(req.refId())).data();
        checkAccess(receipt.warehouseId());
        if (!"CONFIRMED".equals(receipt.status())) {
            throw new BusinessException(ErrorCode.CONFLICT, "Chỉ thanh toán cho phiếu nhập đã xác nhận");
        }
        documents.lockPaymentsOf(Payment.RefType.RECEIPT.name(), receipt.id());
        BigDecimal paidSoFar = paidToSupplier(receipt.id());
        BigDecimal total = receipt.totalAmount();
        if (req.direction() == Payment.Direction.OUT) {
            BigDecimal outstanding = total.subtract(paidSoFar).max(BigDecimal.ZERO);
            if (req.amount().compareTo(outstanding) > 0) {
                throw invalid("amount", "Số tiền vượt số còn phải trả NCC (" + outstanding.toPlainString() + ")");
            }
        } else if (req.amount().compareTo(paidSoFar) > 0) {
            throw invalid("amount", "Số tiền NCC hoàn vượt số đã trả (" + paidSoFar.toPlainString() + ")");
        }
        Payment p = payments.saveAndFlush(newPayment(req, paidAt));
        BigDecimal paid = paidSoFar.add(p.signedFor(Payment.Direction.OUT));
        syncReceiptAfterCommit(receipt.id(), paid);
        return new PaymentResult(PaymentResponse.of(p), new PaymentResult.Document(Payment.RefType.RECEIPT,
                receipt.id(), receipt.code(), receipt.warehouseId(), total, paid,
                total.subtract(paid).max(BigDecimal.ZERO), paymentStatus(total, paid), BigDecimal.ZERO));
    }

    /** Tổng đã trả NCC của phiếu nhập theo sổ payments (OUT cộng, IN trừ). */
    BigDecimal paidToSupplier(Integer receiptId) {
        return payments.findByRefTypeAndRefIdOrderByPaidAtAscIdAsc(Payment.RefType.RECEIPT, receiptId).stream()
                .map(x -> x.signedFor(Payment.Direction.OUT))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Ghi tổng đã trả sang phiếu nhập sau khi commit (giá trị tuyệt đối – gửi lại vẫn đúng). Lỗi chỉ ghi log: sổ
     * payments vẫn đúng, lần thanh toán sau của phiếu sẽ đồng bộ lại.
     */
    private void syncReceiptAfterCommit(Integer receiptId, BigDecimal paid) {
        Runnable sync = () -> {
            try {
                procurement.updatePaid(receiptId, new ProcurementClient.PaidSummary(paid));
            } catch (RuntimeException ex) {
                log.warn("Không đồng bộ được số đã trả của phiếu nhập {} sang procurement: {}", receiptId,
                        ex.toString());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sync.run();
                }
            });
        } else {
            sync.run();
        }
    }

    // ------------------------------------------------------------------ lịch sử

    /**
     * Lịch sử thanh toán (#60). Người không xem được mọi kho phải lọc theo một phiếu bán cụ thể thuộc kho của mình
     * (bảng payments không có cột kho).
     */
    @Transactional(readOnly = true)
    public PageResponse<PaymentResponse> list(Payment.RefType refType, Integer refId, Payment.Direction direction,
            Payment.Method method, LocalDate from, LocalDate to, Pageable pageable) {
        UserContext user = UserContextHolder.get();
        if (refId != null && refType == null) {
            throw invalid("refType", "Lọc theo chứng từ cần cả refType");
        }
        if (!user.allWarehouses()) {
            if (refType != Payment.RefType.EXPORT_SLIP || refId == null) {
                throw new BusinessException(ErrorCode.WAREHOUSE_FORBIDDEN,
                        "Chỉ xem được lịch sử thanh toán của một phiếu bán thuộc kho được gán");
            }
            SalesDocumentDao.SlipRow slip = documents.findSlip(refId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy phiếu xuất"));
            checkAccess(slip.warehouseId());
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw invalid("from", "Từ ngày phải trước đến ngày");
        }
        return PageResponse.of(payments.search(refType, refId, direction, method,
                from == null ? null : from.atStartOfDay(), to == null ? null : to.plusDays(1).atStartOfDay(),
                pageable).map(PaymentResponse::of));
    }

    // ------------------------------------------------------------------ tiện ích

    private Payment newPayment(PaymentRequest req, LocalDateTime paidAt) {
        Payment p = new Payment();
        p.setRefType(req.refType());
        p.setRefId(req.refId());
        p.setDirection(req.direction());
        p.setAmount(req.amount());
        p.setMethod(req.method());
        p.setBankRef(StringUtils.hasText(req.bankRef()) ? req.bankRef().trim() : null);
        p.setPaidAt(paidAt);
        p.setNote(StringUtils.hasText(req.note()) ? req.note().trim() : null);
        p.setCreatedBy(UserContextHolder.get().userId().intValue());
        return p;
    }

    static String paymentStatus(BigDecimal total, BigDecimal paid) {
        if (paid.signum() <= 0) {
            return "UNPAID";
        }
        return paid.compareTo(total) >= 0 ? "PAID" : "PARTIAL";
    }

    static void checkAccess(Integer warehouseId) {
        if (warehouseId == null || !UserContextHolder.get().canAccessWarehouse(warehouseId.longValue())) {
            throw new BusinessException(ErrorCode.WAREHOUSE_FORBIDDEN);
        }
    }

    /** Lỗi nghiệp vụ của service đích giữ nguyên mã; mất kết nối / quá tải → 503. */
    static <T> T downstream(Supplier<T> call) {
        try {
            T result = call.get();
            if (result == null) {
                throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE);
            }
            return result;
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "Không gọi được dịch vụ liên quan, thử lại sau");
        }
    }

    static BusinessException invalid(String field, String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                Map.of(field, message));
    }
}
