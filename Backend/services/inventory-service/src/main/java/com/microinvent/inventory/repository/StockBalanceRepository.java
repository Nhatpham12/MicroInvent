package com.microinvent.inventory.repository;

import com.microinvent.inventory.domain.StockBalance;
import jakarta.persistence.LockModeType;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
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
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface StockBalanceRepository extends JpaRepository<StockBalance, Long>,
        JpaSpecificationExecutor<StockBalance> {

    Optional<StockBalance> findByProductIdAndWarehouseId(Integer productId, Integer warehouseId);

    /** Đọc tồn của (sản phẩm, kho) và khóa dòng tới hết transaction (SELECT … FOR UPDATE). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM StockBalance b WHERE b.productId = :productId AND b.warehouseId = :warehouseId")
    Optional<StockBalance> lock(Integer productId, Integer warehouseId);

    /**
     * Tạo dòng tồn rỗng nếu chưa có, đồng thời khóa X dòng đó. Không dùng INSERT IGNORE: gặp dòng trùng nó chỉ
     * lấy khóa S, rồi lock() xin khóa X → 2 request đồng thời cùng nâng S→X sẽ deadlock (MySQL 1213).
     */
    @Modifying
    @Query(value = """
            INSERT INTO stock_balances (product_id, warehouse_id) VALUES (:productId, :warehouseId)
            ON DUPLICATE KEY UPDATE version = version
            """, nativeQuery = true)
    int insertIfAbsent(Integer productId, Integer warehouseId);

    /**
     * Tồn theo (sản phẩm, kho) trong phạm vi kho được xem ({@code allWarehouses = false} → chỉ {@code ids}).
     * Điều kiện dựng động (xem {@link StockMovementRepository#search}): dạng "(:x IS NULL OR cột = :x)" làm MySQL
     * không dùng được index.
     */
    default Page<StockBalance> search(boolean allWarehouses, Collection<Integer> ids, Integer productId,
            Boolean hasStock, Pageable pageable) {
        Specification<StockBalance> spec = (root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            if (!allWarehouses) {
                where.add(root.get("warehouseId").in(ids));
            }
            if (productId != null) {
                where.add(cb.equal(root.get("productId"), productId));
            }
            if (hasStock != null) {
                where.add(hasStock ? cb.gt(root.get("qtyOnHand"), 0) : cb.equal(root.get("qtyOnHand"), 0));
            }
            return cb.and(where.toArray(Predicate[]::new));
        };
        return findAll(spec, pageable);
    }

    @Query("""
            SELECT b FROM StockBalance b
            WHERE b.productId = :productId AND (:allWarehouses = TRUE OR b.warehouseId IN :ids)
            ORDER BY b.warehouseId
            """)
    List<StockBalance> findByProductInScope(Integer productId, boolean allWarehouses, Collection<Integer> ids);

    /**
     * Sản phẩm dưới ngưỡng riêng theo kho (product_warehouse_settings). Có ngưỡng mà chưa từng nhập → khả dụng 0.
     * Ngưỡng chung products.min_stock (catalog-service) xét ở MinStockService.
     */
    @Query(value = """
            SELECT s.product_id AS productId, s.warehouse_id AS warehouseId, s.min_stock AS minStock,
                   COALESCE(b.qty_on_hand - b.qty_hold - b.qty_damaged, 0) AS available
            FROM product_warehouse_settings s
            LEFT JOIN stock_balances b ON b.product_id = s.product_id AND b.warehouse_id = s.warehouse_id
            WHERE COALESCE(b.qty_on_hand - b.qty_hold - b.qty_damaged, 0) < s.min_stock
              AND (:allWarehouses = TRUE OR s.warehouse_id IN (:ids))
            ORDER BY s.warehouse_id, s.product_id
            """, nativeQuery = true)
    List<BelowMinRow> findBelowMin(boolean allWarehouses, Collection<Integer> ids);

    /** Khả dụng của các dòng tồn chưa đặt ngưỡng riêng theo kho, cho danh sách sản phẩm có ngưỡng chung. */
    @Query(value = """
            SELECT b.product_id AS productId, b.warehouse_id AS warehouseId,
                   b.qty_on_hand - b.qty_hold - b.qty_damaged AS available
            FROM stock_balances b
            LEFT JOIN product_warehouse_settings s ON s.product_id = b.product_id AND s.warehouse_id = b.warehouse_id
            WHERE s.product_id IS NULL AND b.product_id IN (:productIds)
              AND (:allWarehouses = TRUE OR b.warehouse_id IN (:ids))
            ORDER BY b.warehouse_id, b.product_id
            """, nativeQuery = true)
    List<AvailableRow> findAvailableWithoutSetting(boolean allWarehouses, Collection<Integer> ids,
            Collection<Integer> productIds);

    interface AvailableRow {
        Integer getProductId();

        Integer getWarehouseId();

        Integer getAvailable();
    }

    interface BelowMinRow {
        Integer getProductId();

        Integer getWarehouseId();

        Integer getMinStock();

        Integer getAvailable();
    }

    /** Tồn của 1 sản phẩm ở các kho đang hoạt động khác (gợi ý kho khác khi thiếu hàng). */
    @Query("""
            SELECT b FROM StockBalance b, Warehouse w
            WHERE w.id = b.warehouseId AND w.status = com.microinvent.inventory.domain.Warehouse.Status.ACTIVE
              AND b.productId = :productId AND b.warehouseId <> :excludeWarehouseId
              AND b.qtyOnHand - b.qtyHold - b.qtyDamaged > 0
            ORDER BY b.warehouseId
            """)
    List<StockBalance> findAvailableElsewhere(Integer productId, Integer excludeWarehouseId);

    /** Sản phẩm đang có tồn thực trong kho (kiểm kê toàn kho). */
    @Query("SELECT b.productId FROM StockBalance b WHERE b.warehouseId = :warehouseId AND b.qtyOnHand > 0"
            + " ORDER BY b.productId")
    List<Integer> findProductIdsInStock(Integer warehouseId);

    /**
     * Giá vốn bình quân của sản phẩm ở các kho khác đang có tồn (bình quân theo số tồn); null nếu không kho nào có –
     * giá cho hàng thừa kiểm kê khi kho kiểm chưa có giá vốn.
     */
    @Query(value = """
            SELECT ROUND(SUM(avg_cost * qty_on_hand) / SUM(qty_on_hand), 2) FROM stock_balances
            WHERE product_id = :productId AND warehouse_id <> :warehouseId AND qty_on_hand > 0 AND avg_cost > 0
            """, nativeQuery = true)
    BigDecimal avgCostElsewhere(Integer productId, Integer warehouseId);
}
