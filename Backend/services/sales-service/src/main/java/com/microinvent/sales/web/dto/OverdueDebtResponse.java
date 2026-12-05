package com.microinvent.sales.web.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Một phiếu bán nợ quá hạn (#57).
 *
 * @param dueDate hạn thanh toán ghi trên phiếu, không có thì = ngày xuất + số ngày nợ cho phép (mặc định 30)
 * @param daysOverdue số ngày đã quá hạn (≥ 0)
 */
public record OverdueDebtResponse(Integer slipId, String slipCode, Integer warehouseId, Integer customerId,
        String customerCode, String customerName, String phone, LocalDateTime exportDate, LocalDate dueDate,
        long daysSinceExport, long daysOverdue, BigDecimal totalAmount, BigDecimal paidAmount,
        BigDecimal outstanding) {
}
