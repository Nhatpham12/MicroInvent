package com.microinvent.rental.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/**
 * Phiếu cho thuê (PCT-) / cho mượn (PCM-) – SRS 3.5. Hàng rời kho ngay khi lập phiếu (giữ + trừ tồn qua inventory).
 * Trạng thái: ACTIVE → PARTIAL_RETURNED → RETURNED; CANCELLED khi hủy phiếu chưa trả gì. Quá hạn tính theo dueDate
 * (cờ {@code overdue} khi xem), không lưu trạng thái OVERDUE.
 */
@Entity
@Table(name = "rental_contracts")
@Getter
@Setter
public class RentalContract {

    public enum Type { RENT, LOAN }

    public enum Status { ACTIVE, PARTIAL_RETURNED, RETURNED, OVERDUE, CANCELLED }

    public enum PaymentStatus { UNPAID, PARTIAL, PAID }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(name = "rental_type", nullable = false)
    private Type rentalType;

    /** Kho xuất cho thuê. */
    @Column(name = "warehouse_id", nullable = false)
    private Integer warehouseId;

    @Column(name = "customer_id", nullable = false)
    private Integer customerId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "customer_snapshot")
    private Map<String, Object> customerSnapshot;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;

    @Column(name = "deposit_amount", nullable = false, precision = 18, scale = 2)
    private BigDecimal depositAmount = BigDecimal.ZERO;

    /** Tiền cọc đã trừ vào tiền phạt. */
    @Column(name = "deposit_deducted", nullable = false, precision = 18, scale = 2)
    private BigDecimal depositDeducted = BigDecimal.ZERO;

    /** Σ số lượng × giá thuê/ngày × số ngày thuê (hàng mượn = 0). */
    @Column(name = "total_rent", nullable = false, precision = 18, scale = 2)
    private BigDecimal totalRent = BigDecimal.ZERO;

    @Column(name = "penalty_amount", nullable = false, precision = 18, scale = 2)
    private BigDecimal penaltyAmount = BigDecimal.ZERO;

    /** Thanh toán do payments (Nhật) ghi nhận. */
    @Column(name = "paid_amount", nullable = false, precision = 18, scale = 2)
    private BigDecimal paidAmount = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false)
    private PaymentStatus paymentStatus = PaymentStatus.UNPAID;

    @Column(columnDefinition = "TEXT")
    private String note;

    @Column(name = "created_by", nullable = false)
    private Integer createdBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @OneToMany(mappedBy = "contract", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<RentalItem> items = new ArrayList<>();

    @OneToMany(mappedBy = "contract", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<RentalReturn> returns = new ArrayList<>();

    public boolean isOpen() {
        return status == Status.ACTIVE || status == Status.PARTIAL_RETURNED || status == Status.OVERDUE;
    }

    /**
     * Số ngày tính tiền thuê nếu trả vào ngày {@code until}: từ ngày bắt đầu tới {@code until} nhưng không quá hạn trả
     * (quá hạn thì tính phạt riêng), tối thiểu 1 ngày.
     */
    public long rentDays(LocalDate until) {
        LocalDate end = until.isBefore(dueDate) ? until : dueDate;
        return Math.max(1, ChronoUnit.DAYS.between(startDate, end));
    }

    /**
     * Tiền thuê đã phát sinh tới hôm nay: tiền đã chốt ở các lượt trả (total_rent) + phần chưa trả tính tới
     * min(hôm nay, hạn trả). Phiếu đã đóng chỉ còn phần đã chốt.
     */
    public BigDecimal accruedRent(LocalDate today) {
        if (!isOpen()) {
            return totalRent;
        }
        long days = rentDays(today);
        return items.stream().map(i -> i.getDailyRate().multiply(BigDecimal.valueOf((long) i.remaining() * days)))
                .reduce(totalRent, BigDecimal::add);
    }
}
