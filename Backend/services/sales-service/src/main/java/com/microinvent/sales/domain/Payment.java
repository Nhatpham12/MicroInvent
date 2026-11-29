package com.microinvent.sales.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

/**
 * Một lần thu / chi tiền cho chứng từ (SRS 3.7.4, T34). Không sửa / xóa: ghi sai thì ghi một dòng ngược chiều.
 * IN = thu tiền (khách trả, NCC hoàn); OUT = chi tiền (trả NCC, hoàn tiền khách). DEPOSIT_DEDUCT = trừ vào tiền cọc.
 */
@Entity
@Table(name = "payments")
@Getter
@Setter
public class Payment {

    public enum RefType { RECEIPT, EXPORT_SLIP, RENTAL, SALES_RETURN }

    public enum Direction { IN, OUT }

    public enum Method { CASH, BANK_TRANSFER, DEPOSIT_DEDUCT }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "ref_type", nullable = false)
    private RefType refType;

    @Column(name = "ref_id", nullable = false)
    private Integer refId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Direction direction;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Method method;

    @Column(name = "bank_ref", length = 100)
    private String bankRef;

    @Column(name = "paid_at", nullable = false)
    private LocalDateTime paidAt;

    @Column(length = 255)
    private String note;

    /** Header Idempotency-Key của request ghi thanh toán (gửi lại cùng key không ghi lần 2). */
    @Column(name = "idempotency_key", length = 100, unique = true)
    private String idempotencyKey;

    @Column(name = "created_by", nullable = false)
    private Integer createdBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    /** Số tiền có dấu theo chiều của chứng từ: thu khách (+IN) với phiếu bán, chi NCC (+OUT) với phiếu nhập. */
    public BigDecimal signedFor(Direction positive) {
        return direction == positive ? amount : amount.negate();
    }
}
