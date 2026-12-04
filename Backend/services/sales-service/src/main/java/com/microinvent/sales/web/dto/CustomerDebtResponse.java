package com.microinvent.sales.web.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Công nợ một khách hàng (#56) – cộng các phiếu bán đã xuất còn nợ.
 *
 * @param outstanding còn phải thu = tổng − đã thu (đã gồm tiền cọc đã trừ)
 * @param depositRemaining tiền cọc chưa trừ vào phiếu
 * @param netOutstanding còn phải thu sau khi trừ hết tiền cọc còn lại
 * @param overdueAmount phần còn nợ của các phiếu đã quá hạn
 */
public record CustomerDebtResponse(Integer customerId, String customerCode, String customerName, String phone,
        int slipCount, BigDecimal totalAmount, BigDecimal paidAmount, BigDecimal outstanding,
        BigDecimal depositRemaining, BigDecimal netOutstanding, BigDecimal overdueAmount, int overdueSlipCount,
        LocalDate oldestExportDate) {
}
