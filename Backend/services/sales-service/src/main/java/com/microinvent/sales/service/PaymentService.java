package com.microinvent.sales.service;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.common.web.PageResponse;
import com.microinvent.sales.client.ProcurementClient;
import com.microinvent.sales.config.SalesTime;
import com.microinvent.sales.domain.Payment;
import com.microinvent.sales.domain.SalesReturn;
import com.microinvent.sales.repository.PaymentRepository;
import com.microinvent.sales.repository.ReceiptPaymentSyncDao;
import com.microinvent.sales.repository.SalesDocumentDao;
import com.microinvent.sales.repository.SalesReturnRepository;
import com.microinvent.sales.web.dto.PaymentRequest;
import com.microinvent.sales.web.dto.PaymentResponse;
import com.microinvent.sales.web.dto.PaymentResult;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

/**
 * Thanh toán (SRS 3.7.4, T34 – API #59, #60). Bảng payments là sổ thu/chi.
 * <ul>
 * <li>Phiếu bán: khóa dòng export_slips, ghi sổ và cập nhật paid_amount / payment_status trong một transaction.</li>
 * <li>Phiếu nhập (trả NCC): đọc phiếu ở procurement trước (ngoài transaction), khóa dòng receipt_payment_sync của
 * đúng phiếu đó, ghi sổ + tăng version; sau commit {@link ReceiptPaymentSync} gửi tổng sang procurement, lỗi thì
 * job gửi lại.</li>
 * <li>Header Idempotency-Key: gửi lại cùng key trả lại thanh toán đã ghi; cùng mã giao dịch ngân hàng (bankRef)
 * không ghi 2 lần cho một chứng từ.</li>
 * <li>Phiếu đổi trả (SALES_RETURN): chỉ OUT = hoàn tiền thật cho khách (refundAmount, phần khách được mà không bù
 * vào nợ phiếu gốc / phiếu hàng đổi), tổng đã hoàn ≤ refundAmount; không đụng paid_amount của phiếu bán gốc.</li>
 * </ul>
 * Thuê/mượn nối vào đây khi có phần đó.
 */
@Service
public class PaymentService {

    /** Vai trò được chi tiền trả NCC (nhân viên bán chỉ thu tiền phiếu bán). */
    static final Set<String> RECEIPT_ROLES = Set.of("ADMIN", "MANAGER", "ACCOUNTANT");

    /** paidAt / bộ lọc ngày không được trước năm này (DATETIME của MySQL từ năm 1000; dữ liệu thật từ 2000). */
    static final int MIN_YEAR = 2000;

    private final PaymentRepository payments;
    private final SalesDocumentDao documents;
    private final SalesReturnRepository salesReturns;
    private final ProcurementClient procurement;
    private final ReceiptPaymentSyncDao receiptLocks;
    private final ReceiptPaymentSync receiptSync;
    private final TransactionOperations tx;
    private final Clock clock;
    private final PaymentAudit audit;

    @Autowired
    public PaymentService(PaymentRepository payments, SalesDocumentDao documents, SalesReturnRepository salesReturns,
            ProcurementClient procurement, ReceiptPaymentSyncDao receiptLocks, ReceiptPaymentSync receiptSync,
            PlatformTransactionManager txManager, PaymentAudit audit) {
        this(payments, documents, salesReturns, procurement, receiptLocks, receiptSync,
                new TransactionTemplate(txManager), Clock.system(SalesTime.ZONE), audit);
    }

    PaymentService(PaymentRepository payments, SalesDocumentDao documents, SalesReturnRepository salesReturns,
            ProcurementClient procurement, ReceiptPaymentSyncDao receiptLocks, ReceiptPaymentSync receiptSync,
            TransactionOperations tx, Clock clock, PaymentAudit audit) {
        this.payments = payments;
        this.documents = documents;
        this.salesReturns = salesReturns;
        this.procurement = procurement;
        this.receiptLocks = receiptLocks;
        this.receiptSync = receiptSync;
        this.tx = tx;
        this.clock = clock;
        this.audit = audit;
    }

    public PaymentResult create(PaymentRequest req) {
        return create(req, null);
    }

    public PaymentResult create(PaymentRequest req, String idempotencyKey) {
        String key = StringUtils.hasText(idempotencyKey) ? idempotencyKey.trim() : null;
        if (key != null && key.length() > 100) {
            throw invalid("Idempotency-Key", "Tối đa 100 ký tự");
        }
        if (req.refType() == Payment.RefType.RECEIPT) {
            requireReceiptRole(); // trước replay: SALES không xem được thanh toán NCC qua Idempotency-Key
        }
        if (key != null) {
            Optional<Payment> done = payments.findByIdempotencyKey(key);
            if (done.isPresent()) {
                return replay(done.get(), req);
            }
        }
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime paidAt = req.paidAt() == null ? now : req.paidAt();
        if (paidAt.isAfter(now.plusMinutes(5))) {
            throw invalid("paidAt", "Ngày thanh toán không được ở tương lai");
        }
        if (paidAt.getYear() < MIN_YEAR) {
            throw invalid("paidAt", "Ngày thanh toán không hợp lệ (từ năm " + MIN_YEAR + ")");
        }
        if (req.method() == Payment.Method.BANK_TRANSFER && !StringUtils.hasText(req.bankRef())) {
            throw invalid("bankRef", "Chuyển khoản cần mã giao dịch ngân hàng");
        }
        try {
            return switch (req.refType()) {
                case EXPORT_SLIP -> tx.execute(st -> payExportSlip(req, paidAt, key));
                case RECEIPT -> payReceipt(req, paidAt, key);
                case SALES_RETURN -> tx.execute(st -> refundSalesReturn(req, paidAt, key));
                case RENTAL -> throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "Chưa hỗ trợ thanh toán cho " + req.refType() + " (làm cùng phần thuê/mượn)");
            };
        } catch (DataIntegrityViolationException ex) {
            // Cùng key gửi song song: request kia đã ghi xong (InnoDB chờ nó commit rồi mới báo trùng) → trả kết quả cũ
            Optional<Payment> done = key == null ? Optional.empty() : payments.findByIdempotencyKey(key);
            if (done.isPresent()) {
                return replay(done.get(), req);
            }
            throw ex;
        }
    }

    private static void requireReceiptRole() {
        if (RECEIPT_ROLES.stream().noneMatch(UserContextHolder.get()::hasRole)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ kế toán / quản lý được chi tiền trả NCC");
        }
    }

    // ------------------------------------------------------------------ phiếu bán

    private PaymentResult payExportSlip(PaymentRequest req, LocalDateTime paidAt, String key) {
        SalesDocumentDao.SlipRow slip = documents.lockSlip(req.refId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy phiếu xuất"));
        checkAccess(slip.warehouseId());
        if (!"SALE".equals(slip.exportType())) {
            throw new BusinessException(ErrorCode.CONFLICT, "Chỉ ghi thanh toán cho phiếu xuất bán");
        }
        boolean open = "CONFIRMED".equals(slip.status()) || "EXPORTED".equals(slip.status());
        boolean refund = req.direction() == Payment.Direction.OUT;
        if (!open && !(refund && "CANCELLED".equals(slip.status()))) {
            throw new BusinessException(ErrorCode.CONFLICT, "CANCELLED".equals(slip.status())
                    ? "Phiếu xuất đã hủy: chỉ ghi được hoàn tiền cho khách"
                    : "Phiếu xuất chưa xác nhận, chưa thu tiền được");
        }
        // So với ngày tạo phiếu (không phải ngày xuất): khách trả trước rồi kế toán ghi sau khi xuất vẫn được.
        if (slip.createdAt() != null && paidAt.toLocalDate().isBefore(slip.createdAt().toLocalDate())) {
            throw invalid("paidAt", "Ngày thanh toán không được trước ngày lập phiếu ("
                    + slip.createdAt().toLocalDate() + ")");
        }
        checkBankRef(req);
        BigDecimal amount = req.amount();
        boolean deposit = req.method() == Payment.Method.DEPOSIT_DEDUCT;
        if (!refund) {
            if (amount.compareTo(slip.outstanding()) > 0) {
                throw invalid("amount", "Số tiền vượt số còn phải thu (" + slip.outstanding().toPlainString() + ")");
            }
            if (deposit && amount.compareTo(slip.depositRemaining()) > 0) {
                throw invalid("amount", "Số tiền vượt tiền cọc còn lại (" + slip.depositRemaining().toPlainString()
                        + ")");
            }
        } else if (deposit) {
            // Trả lại vào cọc (đảo một lần trừ cọc): cọc còn lại tăng lên, không trả tiền mặt cho khách.
            if (amount.compareTo(slip.depositUsed()) > 0) {
                throw invalid("amount", "Số tiền trả lại cọc vượt số cọc đã trừ (" + slip.depositUsed().toPlainString()
                        + ")");
            }
        } else if (amount.compareTo(slip.cashPaid()) > 0) {
            throw invalid("amount", "Số tiền hoàn vượt số khách đã trả bằng tiền mặt / chuyển khoản ("
                    + slip.cashPaid().toPlainString() + "); phần trừ cọc thì trả lại vào cọc (method DEPOSIT_DEDUCT)");
        } else if (hasCompletedReturn(slip)) {
            // Tiền khách được do trả hàng đã trừ nợ phiếu này / nằm ở refundAmount của phiếu đổi trả. Hoàn ở đây làm
            // giảm paid_amount → công nợ ảo hiện lại. Chỉ cho hoàn phần khách trả dư (nếu có).
            BigDecimal overpaid = slip.paidAmount().add(slip.returnedCredit()).subtract(slip.totalAmount())
                    .max(BigDecimal.ZERO);
            if (amount.compareTo(overpaid) > 0) {
                throw invalid("amount", "Phiếu đã có đổi trả: ở phiếu này chỉ hoàn được phần khách trả dư ("
                        + overpaid.toPlainString() + "); tiền hoàn do trả hàng ghi theo phiếu đổi trả"
                        + " (refType SALES_RETURN)");
            }
        }
        Payment p = payments.saveAndFlush(newPayment(req, paidAt, key));
        audit.recordCreated(p, slip.code(), slip.warehouseId());
        BigDecimal paid = slip.paidAmount().add(p.signedFor(Payment.Direction.IN));
        String status = paymentStatus(slip.totalAmount(), paid, slip.returnedCredit());
        documents.updateSlipPayment(slip.id(), paid, status);
        BigDecimal depositUsed = deposit ? slip.depositUsed().add(p.signedFor(Payment.Direction.IN))
                : slip.depositUsed();
        BigDecimal depositRemaining = slip.depositAmount().subtract(depositUsed).max(BigDecimal.ZERO);
        return new PaymentResult(PaymentResponse.of(p), slipDocument(slip, paid, status, depositRemaining));
    }

    /** Đã trừ công nợ do đổi / trả: phiếu là phiếu hàng đổi được bù, hoặc là phiếu gốc của phiếu đổi trả đã chốt. */
    private boolean hasCompletedReturn(SalesDocumentDao.SlipRow slip) {
        return slip.returnedCredit().signum() > 0 || salesReturns.existsByExportSlipIdAndStatusIn(slip.id(),
                Set.of(SalesReturn.Status.COMPLETED, SalesReturn.Status.COMPLETING));
    }

    private static PaymentResult.Document slipDocument(SalesDocumentDao.SlipRow slip, BigDecimal paid, String status,
            BigDecimal depositRemaining) {
        return new PaymentResult.Document(Payment.RefType.EXPORT_SLIP, slip.id(), slip.code(), slip.warehouseId(),
                slip.totalAmount(), paid, slip.totalAmount().subtract(paid).subtract(slip.returnedCredit())
                        .max(BigDecimal.ZERO), status,
                depositRemaining);
    }

    // ------------------------------------------------------------------ phiếu đổi trả (hoàn tiền khách)

    /**
     * Chi hoàn tiền cho khách theo phiếu đổi trả đã hoàn tất. Khóa dòng phiếu đổi trả: 2 lần hoàn song song không
     * vượt refundAmount. Ghi sổ theo phiếu đổi trả, phiếu bán gốc giữ nguyên paid_amount (phần khách được đã trừ nợ
     * qua returned_credit) → công nợ không "hiện lại".
     */
    private PaymentResult refundSalesReturn(PaymentRequest req, LocalDateTime paidAt, String key) {
        if (req.direction() != Payment.Direction.OUT) {
            throw invalid("direction", "Phiếu đổi trả chỉ ghi hoàn tiền cho khách (OUT); khách trả thêm thì thu ở"
                    + " phiếu hàng đổi");
        }
        if (req.method() == Payment.Method.DEPOSIT_DEDUCT) {
            throw invalid("method", "Phiếu đổi trả không có tiền cọc");
        }
        SalesReturn r = salesReturns.lock(req.refId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy phiếu đổi trả"));
        checkAccess(r.getReturnWarehouseId());
        if (r.getStatus() != SalesReturn.Status.COMPLETED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Chỉ hoàn tiền cho phiếu đổi trả đã hoàn tất");
        }
        if (r.getCompletedAt() != null && paidAt.toLocalDate().isBefore(r.getCompletedAt().toLocalDate())) {
            throw invalid("paidAt", "Ngày hoàn tiền không được trước ngày hoàn tất phiếu đổi trả ("
                    + r.getCompletedAt().toLocalDate() + ")");
        }
        BigDecimal refunded = refundedFor(r.getId());
        BigDecimal left = r.getRefundAmount().subtract(refunded).max(BigDecimal.ZERO);
        if (req.amount().compareTo(left) > 0) {
            throw invalid("amount", "Số tiền vượt số còn phải hoàn cho khách (" + left.toPlainString() + ")");
        }
        checkBankRef(req);
        Payment p = payments.saveAndFlush(newPayment(req, paidAt, key));
        audit.recordCreated(p, r.getCode(), r.getReturnWarehouseId());
        return new PaymentResult(PaymentResponse.of(p), returnDocument(r, refunded.add(p.getAmount())));
    }

    /** Đã hoàn cho khách theo phiếu đổi trả (OUT; IN không ghi được nên chỉ cộng OUT). */
    private BigDecimal refundedFor(Integer salesReturnId) {
        return payments.findByRefTypeAndRefIdOrderByPaidAtAscIdAsc(Payment.RefType.SALES_RETURN, salesReturnId)
                .stream().map(x -> x.signedFor(Payment.Direction.OUT)).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static PaymentResult.Document returnDocument(SalesReturn r, BigDecimal refunded) {
        return new PaymentResult.Document(Payment.RefType.SALES_RETURN, r.getId(), r.getCode(),
                r.getReturnWarehouseId(), r.getRefundAmount(), refunded,
                r.getRefundAmount().subtract(refunded).max(BigDecimal.ZERO),
                paymentStatus(r.getRefundAmount(), refunded), BigDecimal.ZERO);
    }

    // ------------------------------------------------------------------ phiếu nhập (trả NCC)

    private PaymentResult payReceipt(PaymentRequest req, LocalDateTime paidAt, String key) {
        requireReceiptRole();
        if (req.method() == Payment.Method.DEPOSIT_DEDUCT) {
            throw invalid("method", "Phiếu nhập không có tiền cọc");
        }
        // Gọi procurement trước, ngoài transaction: service đích chậm không giữ kết nối DB.
        ProcurementClient.ReceiptInfo receipt = downstream(() -> procurement.info(req.refId())).data();
        checkAccess(receipt.warehouseId());
        if (!"SUPPLIER".equals(receipt.sourceType())) {
            throw new BusinessException(ErrorCode.CONFLICT, "Phiếu nhập không phải nhập từ NCC, không có tiền phải trả");
        }
        boolean supplierRefund = req.direction() == Payment.Direction.IN;
        if (!"CONFIRMED".equals(receipt.status()) && !(supplierRefund && "CANCELLED".equals(receipt.status()))) {
            throw new BusinessException(ErrorCode.CONFLICT, "CANCELLED".equals(receipt.status())
                    ? "Phiếu nhập đã hủy: chỉ ghi được NCC hoàn tiền"
                    : "Chỉ thanh toán cho phiếu nhập đã xác nhận");
        }
        // So với ngày tạo phiếu nhập: đặt cọc / trả NCC trước ngày nhập hàng vẫn ghi được.
        if (receipt.createdAt() != null && paidAt.toLocalDate().isBefore(receipt.createdAt().toLocalDate())) {
            throw invalid("paidAt", "Ngày thanh toán không được trước ngày lập phiếu nhập ("
                    + receipt.createdAt().toLocalDate() + ")");
        }
        receiptLocks.ensureRow(receipt.id());
        PaymentResult result = tx.execute(st -> {
            long version = receiptLocks.lock(receipt.id());
            checkBankRef(req);
            BigDecimal paidSoFar = ReceiptPaymentSync.paidToSupplier(payments, receipt.id());
            BigDecimal total = receipt.totalAmount();
            if (!supplierRefund) {
                BigDecimal outstanding = total.subtract(paidSoFar).max(BigDecimal.ZERO);
                if (req.amount().compareTo(outstanding) > 0) {
                    throw invalid("amount", "Số tiền vượt số còn phải trả NCC (" + outstanding.toPlainString() + ")");
                }
            } else if (req.amount().compareTo(paidSoFar) > 0) {
                throw invalid("amount", "Số tiền NCC hoàn vượt số đã trả (" + paidSoFar.toPlainString() + ")");
            }
            Payment p = payments.saveAndFlush(newPayment(req, paidAt, key));
            audit.recordCreated(p, receipt.code(), receipt.warehouseId());
            receiptLocks.bumpVersion(receipt.id(), version);
            BigDecimal paid = paidSoFar.add(p.signedFor(Payment.Direction.OUT));
            return new PaymentResult(PaymentResponse.of(p), receiptDocument(receipt, paid));
        });
        receiptSync.sync(receipt.id()); // lỗi → ReceiptPaymentSyncJob gửi lại
        return result;
    }

    private static PaymentResult.Document receiptDocument(ProcurementClient.ReceiptInfo receipt, BigDecimal paid) {
        BigDecimal total = receipt.totalAmount();
        return new PaymentResult.Document(Payment.RefType.RECEIPT, receipt.id(), receipt.code(),
                receipt.warehouseId(), total, paid, total.subtract(paid).max(BigDecimal.ZERO),
                paymentStatus(total, paid), BigDecimal.ZERO);
    }

    // ------------------------------------------------------------------ chống ghi trùng

    /** Cùng mã giao dịch ngân hàng đã ghi cùng chiều cho chứng từ này → 409 (bấm gửi 2 lần, nhập lại sao kê). */
    private void checkBankRef(PaymentRequest req) {
        if (StringUtils.hasText(req.bankRef()) && payments.existsByRefTypeAndRefIdAndDirectionAndBankRefIgnoreCase(
                req.refType(), req.refId(), req.direction(), req.bankRef().trim())) {
            throw new BusinessException(ErrorCode.CONFLICT, "Mã giao dịch " + req.bankRef().trim()
                    + " đã được ghi cho chứng từ này");
        }
    }

    /** Request gửi lại cùng Idempotency-Key: trả thanh toán đã ghi (không ghi lần 2) với tình trạng hiện tại. */
    private PaymentResult replay(Payment p, PaymentRequest req) {
        String bankRef = StringUtils.hasText(req.bankRef()) ? req.bankRef().trim() : null;
        boolean same = p.getRefType() == req.refType() && Objects.equals(p.getRefId(), req.refId())
                && p.getDirection() == req.direction() && p.getMethod() == req.method()
                && p.getAmount().compareTo(req.amount()) == 0 && Objects.equals(p.getBankRef(), bankRef);
        if (!same) {
            throw new BusinessException(ErrorCode.CONFLICT, "Idempotency-Key đã dùng cho một thanh toán khác");
        }
        if (p.getRefType() == Payment.RefType.EXPORT_SLIP) {
            SalesDocumentDao.SlipRow slip = documents.findSlip(p.getRefId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy phiếu xuất"));
            checkAccess(slip.warehouseId());
            return new PaymentResult(PaymentResponse.of(p), slipDocument(slip, slip.paidAmount(),
                    paymentStatus(slip.totalAmount(), slip.paidAmount(), slip.returnedCredit()),
                    slip.depositRemaining()));
        }
        if (p.getRefType() == Payment.RefType.SALES_RETURN) {
            SalesReturn r = salesReturns.findById(p.getRefId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy phiếu đổi trả"));
            checkAccess(r.getReturnWarehouseId());
            return new PaymentResult(PaymentResponse.of(p), returnDocument(r, refundedFor(r.getId())));
        }
        ProcurementClient.ReceiptInfo receipt = downstream(() -> procurement.info(p.getRefId())).data();
        checkAccess(receipt.warehouseId());
        return new PaymentResult(PaymentResponse.of(p),
                receiptDocument(receipt, ReceiptPaymentSync.paidToSupplier(payments, receipt.id())));
    }

    // ------------------------------------------------------------------ lịch sử

    /**
     * Lịch sử thanh toán (#60, ADMIN / ACCOUNTANT / MANAGER). Người không xem được mọi kho phải lọc theo một phiếu
     * bán cụ thể thuộc kho của mình (bảng payments không có cột kho).
     */
    @Transactional(readOnly = true)
    public PageResponse<PaymentResponse> list(Payment.RefType refType, Integer refId, Payment.Direction direction,
            Payment.Method method, LocalDate from, LocalDate to, Pageable pageable) {
        UserContext user = UserContextHolder.get();
        checkDate("from", from);
        checkDate("to", to);
        if (refId != null && refType == null) {
            throw invalid("refType", "Lọc theo chứng từ cần cả refType");
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw invalid("from", "Từ ngày phải trước đến ngày");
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
        return PageResponse.of(payments.search(refType, refId, direction, method,
                from == null ? null : from.atStartOfDay(), to == null ? null : to.plusDays(1).atStartOfDay(),
                pageable).map(PaymentResponse::of));
    }

    /** Ngày lọc ngoài khoảng DATETIME dùng được ("đến ngày" còn cộng 1 ngày) → 400 thay vì 500. */
    static void checkDate(String field, LocalDate date) {
        if (date != null && (date.getYear() < MIN_YEAR || date.getYear() > 9998)) {
            throw invalid(field, "Ngày không hợp lệ (năm " + MIN_YEAR + "–9998)");
        }
    }

    // ------------------------------------------------------------------ tiện ích

    private Payment newPayment(PaymentRequest req, LocalDateTime paidAt, String key) {
        Payment p = new Payment();
        p.setRefType(req.refType());
        p.setRefId(req.refId());
        p.setDirection(req.direction());
        p.setAmount(req.amount());
        p.setMethod(req.method());
        p.setBankRef(StringUtils.hasText(req.bankRef()) ? req.bankRef().trim() : null);
        p.setPaidAt(paidAt);
        p.setNote(StringUtils.hasText(req.note()) ? req.note().trim() : null);
        p.setIdempotencyKey(key);
        p.setCreatedBy(UserContextHolder.get().userId().intValue());
        return p;
    }

    static String paymentStatus(BigDecimal total, BigDecimal paid) {
        return paymentStatus(total, paid, BigDecimal.ZERO);
    }

    /** Đã thu + giảm trừ do đổi / trả (credit) đủ tổng → PAID; có một phần → PARTIAL. */
    static String paymentStatus(BigDecimal total, BigDecimal paid, BigDecimal credit) {
        BigDecimal settled = paid.add(credit);
        if (settled.signum() <= 0) {
            return "UNPAID";
        }
        return settled.compareTo(total) >= 0 ? "PAID" : "PARTIAL";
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
