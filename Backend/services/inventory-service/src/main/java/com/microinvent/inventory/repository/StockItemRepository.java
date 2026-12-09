package com.microinvent.inventory.repository;

import com.microinvent.inventory.domain.StockItem;
import jakarta.persistence.LockModeType;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface StockItemRepository extends JpaRepository<StockItem, Long>, JpaSpecificationExecutor<StockItem> {

    /** Serial đã có trong hệ thống (ở bất kỳ kho / trạng thái nào). */
    Optional<StockItem> findBySerial(String serial);

    /** Sản phẩm đã từng nhập serial = sản phẩm quản lý serial (inventory không lưu cờ has_serial của catalog). */
    boolean existsByProductId(Integer productId);

    /**
     * Đơn vị có serial đang nằm trong các kho được xem; lọc sản phẩm / trạng thái / một phần serial.
     * {@code keyword} đã chuẩn hóa dạng "%abc%" chữ thường, ký tự đại diện đã thoát bằng '!'. Điều kiện dựng động (xem
     * {@link StockMovementRepository#search}): dạng "(:x IS NULL OR cột = :x)" làm MySQL không dùng được index.
     */
    default Page<StockItem> search(boolean allWarehouses, Collection<Integer> ids, Integer productId,
            StockItem.Status status, String keyword, Pageable pageable) {
        Specification<StockItem> spec = (root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            if (!allWarehouses) {
                where.add(cb.or(root.get("warehouseId").in(ids), root.get("lastWarehouseId").in(ids)));
            }
            if (productId != null) {
                where.add(cb.equal(root.get("productId"), productId));
            }
            if (status != null) {
                where.add(cb.equal(root.get("status"), status));
            }
            if (keyword != null) {
                where.add(cb.like(cb.lower(root.get("serial")), keyword, '!'));
            }
            return cb.and(where.toArray(Predicate[]::new));
        };
        return findAll(spec, pageable);
    }

    /** Đọc không khóa (vd tính giá trị phiếu chuyển theo giá vốn từng serial). */
    List<StockItem> findBySerialIn(Collection<String> serials);

    @Query("SELECT i.serial FROM StockItem i WHERE i.serial IN :serials")
    List<String> findExistingSerials(Collection<String> serials);

    /** Khóa các đơn vị theo serial (thứ tự serial tăng dần) – 2 phiếu giữ cùng serial chỉ 1 phiếu thành công. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM StockItem i WHERE i.serial IN :serials ORDER BY i.serial")
    List<StockItem> lockBySerials(Collection<String> serials);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM StockItem i WHERE i.id IN :ids ORDER BY i.id")
    List<StockItem> lockByIds(Collection<Long> ids);

    /** Serial của sản phẩm đang nằm trong kho (có thể / đang giữ / hỏng), không khóa – ghi lại lúc đếm kiểm kê. */
    @Query("""
            SELECT i.serial FROM StockItem i
            WHERE i.productId = :productId AND i.warehouseId = :warehouseId
              AND i.status IN (com.microinvent.inventory.domain.StockItem.Status.AVAILABLE,
                               com.microinvent.inventory.domain.StockItem.Status.HOLD,
                               com.microinvent.inventory.domain.StockItem.Status.DAMAGED)
            ORDER BY i.serial
            """)
    List<String> findSerialsInWarehouse(Integer productId, Integer warehouseId);

    /** Khóa các đơn vị của sản phẩm đang nằm trong kho (có thể / đang giữ / hỏng) – kiểm kê theo serial. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT i FROM StockItem i
            WHERE i.productId = :productId AND i.warehouseId = :warehouseId
              AND i.status IN (com.microinvent.inventory.domain.StockItem.Status.AVAILABLE,
                               com.microinvent.inventory.domain.StockItem.Status.HOLD,
                               com.microinvent.inventory.domain.StockItem.Status.DAMAGED)
            ORDER BY i.serial
            """)
    List<StockItem> lockInWarehouse(Integer productId, Integer warehouseId);
}
