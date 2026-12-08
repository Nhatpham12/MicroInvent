package com.microinvent.rental.repository;

import com.microinvent.rental.domain.RentalContract;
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

public interface RentalContractRepository extends JpaRepository<RentalContract, Integer> {

    /** Khóa phiếu tới hết transaction – 2 lần trả / gia hạn / hủy cùng phiếu chạy tuần tự. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM RentalContract c WHERE c.id = :id")
    Optional<RentalContract> lock(Integer id);

    /**
     * Phiếu trong phạm vi kho được xem (kho xuất). {@code dueBefore}: còn mở và hạn trả trước ngày này (quá hạn khi
     * = hôm nay; sắp hết hạn khi = hôm nay + N + 1).
     */
    @Query("""
            SELECT c FROM RentalContract c
            WHERE (:allWarehouses = TRUE OR c.warehouseId IN :ids)
              AND (:warehouseId IS NULL OR c.warehouseId = :warehouseId)
              AND (:type IS NULL OR c.rentalType = :type)
              AND (:status IS NULL OR c.status = :status)
              AND (:customerId IS NULL OR c.customerId = :customerId)
              AND (:dueBefore IS NULL OR (c.dueDate < :dueBefore
                   AND c.status IN (com.microinvent.rental.domain.RentalContract.Status.ACTIVE,
                                    com.microinvent.rental.domain.RentalContract.Status.PARTIAL_RETURNED,
                                    com.microinvent.rental.domain.RentalContract.Status.OVERDUE)))
              AND (:createdFrom IS NULL OR c.createdAt >= :createdFrom)
              AND (:createdTo IS NULL OR c.createdAt < :createdTo)
            """)
    Page<RentalContract> search(boolean allWarehouses, Collection<Integer> ids, Integer warehouseId,
            RentalContract.Type type, RentalContract.Status status, Integer customerId, LocalDate dueBefore,
            LocalDateTime createdFrom, LocalDateTime createdTo, Pageable pageable);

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
