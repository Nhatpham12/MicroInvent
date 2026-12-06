package com.microinvent.inventory.domain;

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
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

/**
 * Phiếu chuyển kho PCK-yyyy-nnnn (SRS 3.10.5, UC-004/005). Luồng: DRAFT → PENDING → APPROVED → IN_TRANSIT →
 * RECEIVED | DISCREPANCY → COMPLETED; hủy được khi chưa xuất (DRAFT / PENDING / APPROVED → CANCELLED).
 */
@Entity
@Table(name = "stock_transfers")
@Getter
@Setter
public class StockTransfer {

    public enum Status { DRAFT, PENDING, APPROVED, IN_TRANSIT, RECEIVED, DISCREPANCY, COMPLETED, CANCELLED }

    public enum ShippingMethod { INTERNAL, CARRIER }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Column(name = "from_warehouse_id", nullable = false)
    private Integer fromWarehouseId;

    @Column(name = "to_warehouse_id", nullable = false)
    private Integer toWarehouseId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.DRAFT;

    @Column(name = "created_by", nullable = false)
    private Integer createdBy;

    @Column(name = "approved_by")
    private Integer approvedBy;

    @Column(name = "shipped_by")
    private Integer shippedBy;

    @Column(name = "received_by")
    private Integer receivedBy;

    @Column(name = "shipped_at")
    private LocalDateTime shippedAt;

    @Column(name = "expected_date")
    private LocalDate expectedDate;

    @Column(name = "received_at")
    private LocalDateTime receivedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "shipping_method")
    private ShippingMethod shippingMethod;

    @Column(name = "tracking_no", length = 100)
    private String trackingNo;

    @Column(name = "shipping_cost", nullable = false, precision = 18, scale = 2)
    private BigDecimal shippingCost = BigDecimal.ZERO;

    /** Giá trị theo giá vốn: tính lúc gửi duyệt (áp ngưỡng bỏ qua duyệt), tính lại theo giá vốn thực lúc xuất. */
    @Column(name = "total_value", nullable = false, precision = 18, scale = 2)
    private BigDecimal totalValue = BigDecimal.ZERO;

    private String reason;

    @Column(name = "reject_reason")
    private String rejectReason;

    @Column(columnDefinition = "TEXT")
    private String note;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @OneToMany(mappedBy = "transfer", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<StockTransferItem> items = new ArrayList<>();

    @OneToMany(mappedBy = "transfer", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<TransferDiscrepancy> discrepancies = new ArrayList<>();
}
