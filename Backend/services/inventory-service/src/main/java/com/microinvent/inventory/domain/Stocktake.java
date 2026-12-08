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
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

/**
 * Phiếu kiểm kê PKK-yyyy-nnnn (SRS 3.6). Luồng: DRAFT (vừa lập, đã chụp tồn) → COUNTING (đã nhập số đếm) →
 * PENDING_APPROVAL → COMPLETED (điều chỉnh tồn); hủy được khi chưa duyệt. Mỗi kho chỉ 1 phiếu đang mở.
 */
@Entity
@Table(name = "stocktakes")
@Getter
@Setter
public class Stocktake {

    public enum Status { DRAFT, COUNTING, PENDING_APPROVAL, COMPLETED, CANCELLED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Column(name = "warehouse_id", nullable = false)
    private Integer warehouseId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.DRAFT;

    /** TRUE: kho bị khóa giao dịch (nhập / xuất / giữ / chuyển) từ lúc lập phiếu tới khi duyệt hoặc hủy. */
    @Column(name = "lock_transactions", nullable = false)
    private boolean lockTransactions;

    @Column(name = "created_by", nullable = false)
    private Integer createdBy;

    @Column(name = "approved_by")
    private Integer approvedBy;

    /** Thời điểm chụp số tồn hệ thống. */
    @Column(name = "started_at")
    private LocalDateTime startedAt;

    /** Thời điểm duyệt hoặc hủy. */
    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(columnDefinition = "TEXT")
    private String note;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @OneToMany(mappedBy = "stocktake", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("productId")
    private List<StocktakeItem> items = new ArrayList<>();

    public boolean isOpen() {
        return status == Status.DRAFT || status == Status.COUNTING || status == Status.PENDING_APPROVAL;
    }
}
