package com.microinvent.report.report;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.context.UserContextHolder;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Phạm vi kho của một báo cáo (SRS 3.7: một kho, nhiều kho hoặc toàn hệ thống, chỉ trong phạm vi được gán).
 *
 * @param ids null = mọi kho (người xem toàn hệ thống, không lọc); rỗng = người dùng chưa được gán kho nào
 */
public record ReportScope(Set<Integer> ids) {

    public static final ReportScope ALL = new ReportScope(null);

    /**
     * {@code requested} có giá trị → đúng các kho đó (phải có quyền với từng kho); bỏ trống → mọi kho nếu người xem
     * có quyền toàn hệ thống, ngược lại các kho được gán.
     */
    public static ReportScope of(Collection<Integer> requested) {
        UserContext user = UserContextHolder.get();
        if (requested != null && !requested.isEmpty()) {
            Set<Integer> ids = new TreeSet<>();
            for (Integer id : requested) {
                if (id == null || !user.canAccessWarehouse(id.longValue())) {
                    throw new BusinessException(ErrorCode.WAREHOUSE_FORBIDDEN, "Không có quyền xem kho " + id);
                }
                ids.add(id);
            }
            return new ReportScope(Set.copyOf(ids));
        }
        if (user.allWarehouses()) {
            return ALL;
        }
        Set<Integer> ids = new TreeSet<>();
        user.warehouseIds().forEach(id -> ids.add(id.intValue()));
        return new ReportScope(Set.copyOf(ids));
    }

    public boolean all() {
        return ids == null;
    }

    /** Không có kho nào để xem → báo cáo rỗng, không cần truy vấn. */
    public boolean isEmpty() {
        return ids != null && ids.isEmpty();
    }

    public boolean contains(Integer warehouseId) {
        return ids == null || (warehouseId != null && ids.contains(warehouseId));
    }

    /** Danh sách kho để gửi cho service nguồn; null = mọi kho. */
    public List<Integer> list() {
        return ids == null ? null : new TreeSet<>(ids).stream().toList();
    }
}
