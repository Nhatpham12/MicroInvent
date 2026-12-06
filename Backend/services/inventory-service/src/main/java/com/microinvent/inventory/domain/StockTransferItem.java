package com.microinvent.inventory.domain;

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

/** Dòng phiếu chuyển; snapshot sản phẩm lúc lập phiếu, giá vốn ghi lúc xuất, số nhận / hỏng ghi lúc nhận. */
@Entity
@Table(name = "stock_transfer_items")
@Getter
@Setter
public class StockTransferItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transfer_id", nullable = false)
    private StockTransfer transfer;

    @Column(name = "product_id", nullable = false)
    private Integer productId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "product_snapshot", nullable = false)
    private Map<String, Object> productSnapshot;

    @Column(name = "qty_sent", nullable = false)
    private int qtySent;

    /** Giá vốn 1 đơn vị lúc xuất (serial: bình quân giá vốn các serial; không serial: giá vốn bình quân kho nguồn). */
    @Column(name = "unit_cost", precision = 18, scale = 2)
    private BigDecimal unitCost;

    /** Số thực nhận (gồm cả hỏng, có thể lớn hơn qtySent nếu thừa); null khi chưa nhận. */
    @Column(name = "qty_received")
    private Integer qtyReceived;

    @Column(name = "qty_damaged", nullable = false)
    private int qtyDamaged;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "serials_sent")
    private List<String> serialsSent;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "serials_received")
    private List<String> serialsReceived;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "serials_damaged")
    private List<String> serialsDamaged;

    @Column(name = "condition_note")
    private String conditionNote;

    public boolean hasSerials() {
        return serialsSent != null && !serialsSent.isEmpty();
    }
}
