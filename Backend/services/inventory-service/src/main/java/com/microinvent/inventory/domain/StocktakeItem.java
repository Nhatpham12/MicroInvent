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
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Dòng kiểm kê: số tồn hệ thống (tồn thực, gồm hàng giữ / hỏng, không gồm hàng đang chuyển đến), số đếm thực tế, serial
 * quét được. Số hệ thống chụp lúc lập phiếu, rồi ghi lại theo tồn lúc nhập số đếm của dòng – để phần lệch không tính lại
 * các giao dịch xảy ra giữa 2 thời điểm khi phiếu không khóa kho. Cột diff_qty do MySQL tự tính nên không map.
 */
@Entity
@Table(name = "stocktake_items")
@Getter
@Setter
public class StocktakeItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "stocktake_id", nullable = false)
    private Stocktake stocktake;

    @Column(name = "product_id", nullable = false)
    private Integer productId;

    /**
     * code / name / unit (và defaultPriceIn nếu catalog có – giá hàng thừa khi kho chưa có giá vốn) từ catalog lúc lập
     * phiếu; null nếu catalog không còn sản phẩm.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "product_snapshot")
    private Map<String, Object> productSnapshot;

    @Column(name = "has_serial", nullable = false)
    private boolean hasSerial;

    @Column(name = "system_qty", nullable = false)
    private int systemQty;

    @Column(name = "actual_qty")
    private Integer actualQty;

    /** Lúc nhập số đếm; null khi chưa đếm. */
    @Column(name = "counted_at")
    private LocalDateTime countedAt;

    /** Số tồn thực đã cộng / trừ lúc duyệt; null khi chưa duyệt. */
    @Column(name = "adjusted_qty")
    private Integer adjustedQty;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "scanned_serials")
    private List<String> scannedSerials;

    /** Serial đang ở kho lúc nhập số đếm – lúc duyệt chỉ ghi nhận mất trong tập này (serial nhập sau không bị tính). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "serials_expected")
    private List<String> serialsExpected;

    /** Lúc duyệt: serial đang ở kho mà không quét được → ghi nhận mất. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "serials_missing")
    private List<String> serialsMissing;

    /** Lúc duyệt: serial đã ghi nhận mất, nay quét thấy ở kho → nhập lại tồn. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "serials_found")
    private List<String> serialsFound;

    private String note;

    public Integer diffQty() {
        return actualQty == null ? null : actualQty - systemQty;
    }
}
