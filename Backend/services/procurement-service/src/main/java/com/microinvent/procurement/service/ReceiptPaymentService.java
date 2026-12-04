package com.microinvent.procurement.service;

import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import com.microinvent.procurement.domain.GoodsReceipt;
import com.microinvent.procurement.repository.GoodsReceiptRepository;
import com.microinvent.procurement.web.internal.ReceiptPaymentInfo;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phần phiếu nhập mà thanh toán NCC (sales-service, T34) cần: đọc phiếu, danh sách phải trả, và đồng bộ tổng đã
 * trả về paid_amount / payment_status để màn phiếu nhập hiển thị. Nguồn sự thật của tiền đã trả là bảng payments
 * của sales-service.
 */
@Service
@Transactional
public class ReceiptPaymentService {

    private final GoodsReceiptRepository receipts;

    public ReceiptPaymentService(GoodsReceiptRepository receipts) {
        this.receipts = receipts;
    }

    @Transactional(readOnly = true)
    public ReceiptPaymentInfo info(Integer id) {
        return ReceiptPaymentInfo.of(find(id));
    }

    @Transactional(readOnly = true)
    public List<ReceiptPaymentInfo> payables(Integer supplierId, Integer warehouseId) {
        return receipts.findPayables(supplierId, warehouseId).stream().map(ReceiptPaymentInfo::of).toList();
    }

    /**
     * Ghi tổng đã trả NCC (giá trị tuyệt đối tính từ sổ payments của sales) kèm version tăng dần. Gửi lại cùng
     * version / version cũ hơn thì bỏ qua và trả số hiện tại. Phiếu đã hủy vẫn nhận để ghi NCC hoàn tiền.
     */
    public ReceiptPaymentInfo updatePaid(Integer id, BigDecimal paidAmount, long version) {
        GoodsReceipt r = receipts.lock(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy phiếu nhập"));
        if (r.getStatus() != GoodsReceipt.Status.CONFIRMED && r.getStatus() != GoodsReceipt.Status.CANCELLED) {
            throw new BusinessException(ErrorCode.CONFLICT, "Chỉ ghi thanh toán cho phiếu nhập đã xác nhận / đã hủy");
        }
        GoodsReceipt.PaymentStatus status = statusOf(r.getTotalAmount(), paidAmount);
        if (receipts.updatePaymentIfNewer(id, paidAmount, status.name(), version) == 0) {
            return ReceiptPaymentInfo.of(r);
        }
        return ReceiptPaymentInfo.of(r, paidAmount, status);
    }

    static GoodsReceipt.PaymentStatus statusOf(BigDecimal total, BigDecimal paid) {
        if (paid.signum() <= 0) {
            return GoodsReceipt.PaymentStatus.UNPAID;
        }
        return paid.compareTo(total) >= 0 ? GoodsReceipt.PaymentStatus.PAID : GoodsReceipt.PaymentStatus.PARTIAL;
    }

    private GoodsReceipt find(Integer id) {
        return receipts.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Không tìm thấy phiếu nhập"));
    }
}
