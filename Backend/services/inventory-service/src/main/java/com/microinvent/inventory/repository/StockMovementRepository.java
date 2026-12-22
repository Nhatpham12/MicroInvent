package com.microinvent.inventory.repository;

import com.microinvent.inventory.domain.StockMovement;
import jakarta.persistence.criteria.Predicate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface StockMovementRepository extends JpaRepository<StockMovement, Long>,
        JpaSpecificationExecutor<StockMovement> {

    /**
     * Nhật ký biến động trong các kho được xem; khoảng thời gian [from, to). Điều kiện dựng động – chỉ bộ lọc có
     * giá trị mới vào câu SQL: dạng "(:x IS NULL OR cột = :x)" làm MySQL bỏ covering index, COUNT trên bảng
     * triệu dòng chậm gấp ~8 lần (đo T51, Docs/Bao_cao_hieu_nang_W9_Quan.md).
     */
    default Page<StockMovement> search(boolean allWarehouses, Collection<Integer> ids, Integer productId,
            StockMovement.Type type, LocalDateTime from, LocalDateTime to, Pageable pageable) {
        Specification<StockMovement> spec = (root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            if (!allWarehouses) {
                where.add(root.get("warehouseId").in(ids));
            }
            if (productId != null) {
                where.add(cb.equal(root.get("productId"), productId));
            }
            if (type != null) {
                where.add(cb.equal(root.get("movementType"), type));
            }
            if (from != null) {
                where.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            }
            if (to != null) {
                where.add(cb.lessThan(root.get("createdAt"), to));
            }
            return cb.and(where.toArray(Predicate[]::new));
        };
        return findAll(spec, pageable);
    }

    /** Số lượng còn lại (tổng qty_change) mà 1 chứng từ đã đưa vào 1 kho cho 1 sản phẩm – giới hạn số đảo được. */
    @Query("""
            SELECT COALESCE(SUM(m.qtyChange), 0) FROM StockMovement m
            WHERE m.refType = :refType AND m.refId = :refId AND m.productId = :productId AND m.warehouseId = :warehouseId
            """)
    long netQtyOfRef(StockMovement.RefType refType, Integer refId, Integer productId, Integer warehouseId);

    /** Biến động của 1 sản phẩm theo 1 chứng từ (dựng lịch sử của 1 serial: phiếu nhập, phiếu xuất…). */
    List<StockMovement> findByProductIdAndRefTypeAndRefIdOrderById(Integer productId, StockMovement.RefType refType,
            Integer refId);
}
