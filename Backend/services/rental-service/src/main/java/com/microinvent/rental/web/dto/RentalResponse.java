package com.microinvent.rental.web.dto;

import com.microinvent.rental.domain.RentalContract;
import com.microinvent.rental.domain.RentalItem;
import com.microinvent.rental.domain.RentalReturn;
import com.microinvent.rental.domain.RentalReturnItem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Phiếu thuê / mượn; chi tiết kèm dòng hàng và lịch sử trả (danh sách thì items / returns = null). {@code totalRent}:
 * tiền thuê đã phát sinh tới hôm nay (đã chốt ở các lượt trả + phần chưa trả tính tới min(hôm nay, hạn trả)).
 */
public record RentalResponse(Integer id, String code, RentalContract.Type rentalType, Integer warehouseId,
        Integer customerId, Map<String, Object> customerSnapshot, LocalDate startDate, LocalDate dueDate,
        RentalContract.Status status, boolean overdue, long overdueDays, BigDecimal depositAmount,
        BigDecimal depositDeducted, BigDecimal depositRemaining, BigDecimal totalRent, BigDecimal penaltyAmount,
        BigDecimal paidAmount, RentalContract.PaymentStatus paymentStatus, String note, Integer createdBy,
        LocalDateTime createdAt, LocalDateTime updatedAt, List<RentalItemView> items,
        List<RentalReturnView> returns) {

    public record RentalItemView(Long id, Integer productId, Map<String, Object> productSnapshot, int qty,
            int returnedQty, int remainingQty, BigDecimal dailyRate, BigDecimal unitCost, List<String> serials,
            List<String> returnedSerials) {

        static RentalItemView of(RentalItem i) {
            return new RentalItemView(i.getId(), i.getProductId(), i.getProductSnapshot(), i.getQty(),
                    i.getReturnedQty(), i.remaining(), i.getDailyRate(), i.getUnitCost(), nz(i.getSerials()), nz(i.getReturnedSerials()));
        }
    }

    public record RentalReturnView(Integer id, String code, Integer returnWarehouseId, LocalDate returnDate,
            int overdueDays, BigDecimal penaltyAmount, BigDecimal depositDeducted, String note, Integer receivedBy,
            LocalDateTime createdAt, List<RentalReturnLineView> items) {

        static RentalReturnView of(RentalReturn r) {
            return new RentalReturnView(r.getId(), r.getCode(), r.getReturnWarehouseId(), r.getReturnDate(),
                    r.getOverdueDays(), r.getPenaltyAmount(), r.getDepositDeducted(), r.getNote(), r.getReceivedBy(), r.getCreatedAt(),
                    r.getItems().stream().map(RentalReturnLineView::of).toList());
        }
    }

    public record RentalReturnLineView(Long rentalItemId, int qty, List<String> serials,
            RentalReturnItem.Condition condition) {

        static RentalReturnLineView of(RentalReturnItem i) {
            return new RentalReturnLineView(i.getRentalItemId(), i.getQty(), nz(i.getSerials()), i.getItemCondition());
        }
    }

    public static RentalResponse of(RentalContract c, LocalDate today, boolean withLines) {
        long overdueDays = c.isOpen() && c.getDueDate().isBefore(today)
                ? java.time.temporal.ChronoUnit.DAYS.between(c.getDueDate(), today) : 0;
        return new RentalResponse(c.getId(), c.getCode(), c.getRentalType(), c.getWarehouseId(), c.getCustomerId(),
                c.getCustomerSnapshot(), c.getStartDate(), c.getDueDate(), c.getStatus(), overdueDays > 0,
                overdueDays, c.getDepositAmount(), c.getDepositDeducted(),
                c.getDepositAmount().subtract(c.getDepositDeducted()), c.accruedRent(today), c.getPenaltyAmount(),
                c.getPaidAmount(), c.getPaymentStatus(), c.getNote(), c.getCreatedBy(), c.getCreatedAt(),
                c.getUpdatedAt(), withLines ? c.getItems().stream().map(RentalItemView::of).toList() : null,
                withLines ? c.getReturns().stream().map(RentalReturnView::of).toList() : null);
    }

    private static List<String> nz(List<String> list) {
        return list == null ? List.of() : list;
    }
}
