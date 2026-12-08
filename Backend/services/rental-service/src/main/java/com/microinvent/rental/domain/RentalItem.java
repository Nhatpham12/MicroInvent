package com.microinvent.rental.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Dòng phiếu thuê / mượn; snapshot sản phẩm lúc lập phiếu, giá vốn ghi lúc xuất. */
@Entity
@Table(name = "rental_items")
@Getter
@Setter
public class RentalItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "contract_id", nullable = false)
    private RentalContract contract;

    @Column(name = "product_id", nullable = false)
    private Integer productId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "product_snapshot", nullable = false)
    private Map<String, Object> productSnapshot;

    @Column(nullable = false)
    private int qty;

    @Column(name = "returned_qty", nullable = false)
    private int returnedQty;

    /** Giá thuê / ngày / đơn vị; hàng mượn = 0. */
    @Column(name = "daily_rate", nullable = false, precision = 18, scale = 2)
    private BigDecimal dailyRate = BigDecimal.ZERO;

    @Column(name = "unit_cost", precision = 18, scale = 2)
    private BigDecimal unitCost;

    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> serials;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "returned_serials")
    private List<String> returnedSerials;

    public int remaining() {
        return qty - returnedQty;
    }
}
