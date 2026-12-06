package com.microinvent.inventory.repository;

import com.microinvent.inventory.domain.Stocktake;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface StocktakeRepository extends JpaRepository<Stocktake, Integer> {

    /** Khóa phiếu tới hết transaction – 2 thao tác trên cùng phiếu (vd duyệt và hủy) chạy tuần tự. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Stocktake s WHERE s.id = :id")
    Optional<Stocktake> lock(Integer id);

    /** Phiếu trong phạm vi kho được xem ({@code allWarehouses = false} → chỉ {@code ids}). */
    @Query("""
            SELECT s FROM Stocktake s
            WHERE (:allWarehouses = TRUE OR s.warehouseId IN :ids)
              AND (:warehouseId IS NULL OR s.warehouseId = :warehouseId)
              AND (:status IS NULL OR s.status = :status)
            """)
    Page<Stocktake> search(boolean allWarehouses, Collection<Integer> ids, Integer warehouseId,
            Stocktake.Status status, Pageable pageable);

    /** Phiếu chưa duyệt / hủy của kho (gọi khi đang khóa dòng kho). */
    @Query("""
            SELECT s.code FROM Stocktake s
            WHERE s.warehouseId = :warehouseId
              AND s.status IN (com.microinvent.inventory.domain.Stocktake.Status.DRAFT,
                               com.microinvent.inventory.domain.Stocktake.Status.COUNTING,
                               com.microinvent.inventory.domain.Stocktake.Status.PENDING_APPROVAL)
            """)
    List<String> findOpenCodes(Integer warehouseId);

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
