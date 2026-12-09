package com.microinvent.sales.repository;

import com.microinvent.sales.domain.SalesReturn;
import com.microinvent.sales.domain.SalesReturnItem;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface SalesReturnRepository extends JpaRepository<SalesReturn, Integer> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM SalesReturn r WHERE r.id = :id")
    Optional<SalesReturn> lock(Integer id);

    /** Sau khi lần hoàn tất lỗi mà inventory đã đổi tồn: DRAFT → COMPLETING (transaction riêng). */
    @org.springframework.data.jpa.repository.Modifying
    @Query(value = "UPDATE sales_returns SET status = 'COMPLETING' WHERE id = :id AND status = 'DRAFT'",
            nativeQuery = true)
    int markCompleting(Integer id);

    /** Phiếu xuất gốc đã có phiếu đổi trả ở các trạng thái này (đã / đang trừ công nợ). */
    boolean existsByExportSlipIdAndStatusIn(Integer exportSlipId, Collection<SalesReturn.Status> statuses);

    /** Dòng trả của các phiếu chưa hủy theo 1 phiếu xuất gốc – để không trả quá số đã bán / trả 1 serial 2 lần. */
    @Query("""
            SELECT i FROM SalesReturnItem i
            WHERE i.salesReturn.exportSlipId = :exportSlipId
              AND i.salesReturn.status <> com.microinvent.sales.domain.SalesReturn.Status.CANCELLED
              AND (:excludeId IS NULL OR i.salesReturn.id <> :excludeId)
            """)
    List<SalesReturnItem> activeItemsOfSlip(Integer exportSlipId, Integer excludeId);

    /** Phiếu đổi trả trong phạm vi kho nhận trả được xem. */
    @Query("""
            SELECT r FROM SalesReturn r
            WHERE (:allWarehouses = TRUE OR r.returnWarehouseId IN :ids)
              AND (:warehouseId IS NULL OR r.returnWarehouseId = :warehouseId)
              AND (:exportSlipId IS NULL OR r.exportSlipId = :exportSlipId)
              AND (:status IS NULL OR r.status = :status)
              AND (:type IS NULL OR r.returnType = :type)
              AND (:createdFrom IS NULL OR r.createdAt >= :createdFrom)
              AND (:createdTo IS NULL OR r.createdAt < :createdTo)
            """)
    Page<SalesReturn> search(boolean allWarehouses, Collection<Integer> ids, Integer warehouseId, Integer exportSlipId,
            SalesReturn.Status status, SalesReturn.Type type, LocalDateTime createdFrom, LocalDateTime createdTo,
            Pageable pageable);
}
