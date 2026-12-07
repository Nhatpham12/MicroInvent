package com.microinvent.sales.domain;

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
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

/**
 * Phiếu đổi / trả hàng đã bán PDT-yyyy-nnnn (SRS 3.8). DRAFT (đã giữ hàng đổi) → COMPLETED (nhập hàng trả, xuất hàng
 * đổi, ghi số hoàn / số khách trả thêm) hoặc CANCELLED.
 */
@Entity
@Table(name = "sales_returns")
@Getter
@Setter
public class SalesReturn {

    public enum Type { RETURN, EXCHANGE_HIGHER_EQUAL, EXCHANGE_LOWER }

    /** COMPLETING: lần hoàn tất trước đã đổi tồn ở inventory rồi lỗi – chỉ được hoàn tất lại, không hủy. */
    public enum Status { DRAFT, COMPLETING, COMPLETED, CANCELLED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    /** Phiếu xuất bán gốc. */
    @Column(name = "export_slip_id", nullable = false)
    private Integer exportSlipId;

    /** Kho nhận hàng trả (bất kỳ) – cũng là kho xuất hàng đổi. */
    @Column(name = "return_warehouse_id", nullable = false)
    private Integer returnWarehouseId;

    @Enumerated(EnumType.STRING)
    @Column(name = "return_type", nullable = false)
    private Type returnType;

    @Column(name = "days_since_delivery", nullable = false)
    private int daysSinceDelivery;

    /** Giá trị hàng trả theo giá bán gốc, gồm VAT của phiếu gốc. */
    @Column(name = "return_value", nullable = false, precision = 18, scale = 2)
    private BigDecimal returnValue = BigDecimal.ZERO;

    /** Giá trị hàng đổi (phiếu xuất mới), gồm VAT. */
    @Column(name = "exchange_value", nullable = false, precision = 18, scale = 2)
    private BigDecimal exchangeValue = BigDecimal.ZERO;

    /** % phí theo bảng chính sách. */
    @Column(name = "fee_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal feeRate = BigDecimal.ZERO;

    @Column(name = "fee_amount", nullable = false, precision = 18, scale = 2)
    private BigDecimal feeAmount = BigDecimal.ZERO;

    /** Số hoàn cho khách. */
    @Column(name = "refund_amount", nullable = false, precision = 18, scale = 2)
    private BigDecimal refundAmount = BigDecimal.ZERO;

    /** Số khách phải trả thêm (đổi sang hàng giá trị cao hơn). */
    @Column(name = "amount_due", nullable = false, precision = 18, scale = 2)
    private BigDecimal amountDue = BigDecimal.ZERO;

    /** Phiếu xuất hàng đổi (giữ hàng khi lập, xuất khi hoàn tất). */
    @Column(name = "new_export_slip_id")
    private Integer newExportSlipId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.DRAFT;

    private String reason;

    @Column(name = "created_by", nullable = false)
    private Integer createdBy;

    @Column(name = "completed_by")
    private Integer completedBy;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @OneToMany(mappedBy = "salesReturn", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<SalesReturnItem> items = new ArrayList<>();
}
