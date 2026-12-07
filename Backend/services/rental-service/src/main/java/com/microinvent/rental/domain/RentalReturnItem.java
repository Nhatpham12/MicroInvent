package com.microinvent.rental.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "rental_return_items")
@Getter
@Setter
public class RentalReturnItem {

    public enum Condition { GOOD, DAMAGED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "return_id", nullable = false)
    private RentalReturn rentalReturn;

    @Column(name = "rental_item_id", nullable = false)
    private Long rentalItemId;

    @Column(nullable = false)
    private int qty;

    /** Tiền thuê của SL trả lượt này, chốt lúc trả (hủy phiếu = 0). */
    @Column(name = "rent_amount", nullable = false, precision = 18, scale = 2)
    private BigDecimal rentAmount = BigDecimal.ZERO;

    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> serials;

    @Enumerated(EnumType.STRING)
    @Column(name = "item_condition", nullable = false)
    private Condition itemCondition = Condition.GOOD;
}
