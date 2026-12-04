package com.microinvent.inventory.domain;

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
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * Biên bản sai lệch khi nhận hàng chuyển kho (SRS 3.10.5). {@code qtyDiff}: thiếu / hỏng là số âm, thừa là số dương.
 * Mỗi dòng phiếu có tối đa 1 sai lệch mỗi loại.
 */
@Entity
@Table(name = "transfer_discrepancies")
@Getter
@Setter
public class TransferDiscrepancy {

    public enum Type { MISSING, DAMAGED, EXCESS }

    public enum Resolution { PENDING, RESEND, LOSS, RETURN_TO_SOURCE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transfer_id", nullable = false)
    private StockTransfer transfer;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transfer_item_id", nullable = false)
    private StockTransferItem item;

    @Column(name = "qty_diff", nullable = false)
    private int qtyDiff;

    @Enumerated(EnumType.STRING)
    @Column(name = "diff_type", nullable = false)
    private Type diffType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Resolution resolution = Resolution.PENDING;

    @Column(name = "resolved_by")
    private Integer resolvedBy;

    @Column(name = "resolved_at")
    private LocalDateTime resolvedAt;

    private String note;
}
