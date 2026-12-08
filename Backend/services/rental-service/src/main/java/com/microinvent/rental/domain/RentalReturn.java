package com.microinvent.rental.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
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

/** 1 lần trả hàng thuê / mượn (PTH-), có thể một phần và tại kho khác kho xuất (8.5#7). */
@Entity
@Table(name = "rental_returns")
@Getter
@Setter
public class RentalReturn {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "contract_id", nullable = false)
    private RentalContract contract;

    @Column(name = "return_warehouse_id", nullable = false)
    private Integer returnWarehouseId;

    @Column(name = "return_date", nullable = false)
    private LocalDate returnDate;

    @Column(name = "overdue_days", nullable = false)
    private int overdueDays;

    @Column(name = "penalty_amount", nullable = false, precision = 18, scale = 2)
    private BigDecimal penaltyAmount = BigDecimal.ZERO;

    @Column(name = "deposit_deducted", nullable = false, precision = 18, scale = 2)
    private BigDecimal depositDeducted = BigDecimal.ZERO;

    @Column(columnDefinition = "TEXT")
    private String note;

    @Column(name = "received_by", nullable = false)
    private Integer receivedBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @OneToMany(mappedBy = "rentalReturn", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<RentalReturnItem> items = new ArrayList<>();
}
