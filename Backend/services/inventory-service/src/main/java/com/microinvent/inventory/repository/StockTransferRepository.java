package com.microinvent.inventory.repository;

import com.microinvent.inventory.domain.StockTransfer;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface StockTransferRepository extends JpaRepository<StockTransfer, Integer> {

    /** Khóa phiếu tới hết transaction – 2 thao tác trên cùng phiếu (vd ship và cancel) chạy tuần tự. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM StockTransfer t WHERE t.id = :id")
    Optional<StockTransfer> lock(Integer id);

    /**
     * Phiếu trong phạm vi kho được xem (kho nguồn hoặc kho đích thuộc {@code ids}, hoặc xem mọi kho).
     * {@code overdue}: TRUE = đang chuyển và quá hạn – có ngày dự kiến thì ngày đó trước {@code today}, không có thì
     * xuất trước {@code shippedBefore} (giống {@code TransferService.isOverdue}); FALSE = ngược lại.
     */
    @Query("""
            SELECT t FROM StockTransfer t
            WHERE (:allWarehouses = TRUE OR t.fromWarehouseId IN :ids OR t.toWarehouseId IN :ids)
              AND (:fromWarehouseId IS NULL OR t.fromWarehouseId = :fromWarehouseId)
              AND (:toWarehouseId IS NULL OR t.toWarehouseId = :toWarehouseId)
              AND (:warehouseId IS NULL OR t.fromWarehouseId = :warehouseId OR t.toWarehouseId = :warehouseId)
              AND (:status IS NULL OR t.status = :status)
              AND (:overdue IS NULL
                   OR (:overdue = TRUE AND t.status = com.microinvent.inventory.domain.StockTransfer.Status.IN_TRANSIT
                       AND ((t.expectedDate IS NOT NULL AND t.expectedDate < :today)
                            OR (t.expectedDate IS NULL AND t.shippedAt < :shippedBefore)))
                   OR (:overdue = FALSE AND NOT (t.status = com.microinvent.inventory.domain.StockTransfer.Status.IN_TRANSIT
                       AND ((t.expectedDate IS NOT NULL AND t.expectedDate < :today)
                            OR (t.expectedDate IS NULL AND t.shippedAt < :shippedBefore)))))
              AND (:createdFrom IS NULL OR t.createdAt >= :createdFrom)
              AND (:createdTo IS NULL OR t.createdAt < :createdTo)
            """)
    Page<StockTransfer> search(boolean allWarehouses, Collection<Integer> ids, Integer fromWarehouseId,
            Integer toWarehouseId, Integer warehouseId, StockTransfer.Status status, Boolean overdue,
            LocalDate today, LocalDateTime shippedBefore, LocalDateTime createdFrom, LocalDateTime createdTo, Pageable pageable);

    /** Tăng số thứ tự chứng từ theo (prefix, năm) và khóa dòng tới hết transaction – an toàn khi tạo đồng thời. */
    @Modifying
    @Query(value = """
            INSERT INTO doc_sequences (prefix, year, last_no) VALUES (:prefix, :year, 1)
            ON DUPLICATE KEY UPDATE last_no = last_no + 1
            """, nativeQuery = true)
    int nextSequence(String prefix, int year);

    @Query(value = "SELECT last_no FROM doc_sequences WHERE prefix = :prefix AND year = :year", nativeQuery = true)
    int currentSequence(String prefix, int year);
}
