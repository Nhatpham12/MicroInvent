package com.microinvent.inventory.service;

import com.microinvent.common.alert.AlertCandidate;
import com.microinvent.inventory.repository.ReportSourceDao;
import com.microinvent.inventory.repository.StockBalanceRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cảnh báo phát hiện từ dữ liệu tồn kho cho report-service (T35): tồn dưới ngưỡng, giữ hàng sắp hết hạn, chuyển
 * kho quá hạn / sai lệch, phiếu chuyển / kiểm kê chờ duyệt lâu. Chỉ đọc; report-service lo chống trùng và gửi.
 */
@Service
@Transactional(readOnly = true)
public class InventoryAlertService {

    static final List<String> STOCK_ROLES = List.of("MANAGER", "STOREKEEPER");
    static final List<String> HOLD_ROLES = List.of("MANAGER", "SALES");
    static final List<String> APPROVER_ROLES = List.of("ADMIN", "MANAGER");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy");
    private static final String P = AlertCandidate.PRODUCT_PLACEHOLDER;

    private final StockBalanceRepository balances;
    private final ReportSourceDao dao;
    private final Clock clock;

    public InventoryAlertService(StockBalanceRepository balances, ReportSourceDao dao, Clock clock) {
        this.balances = balances;
        this.dao = dao;
        this.clock = clock;
    }

    /**
     * @param holdWithinHours     giữ hàng hết hạn trong số giờ này thì cảnh báo
     * @param transferOverdueDays phiếu đang chuyển không có ngày dự kiến, đi quá số ngày này là quá hạn
     * @param pendingHours        phiếu chờ duyệt quá số giờ này thì nhắc người duyệt
     */
    public List<AlertCandidate> collect(int holdWithinHours, int transferOverdueDays, int pendingHours) {
        Map<Integer, String> wh = dao.warehouseCodes();
        List<AlertCandidate> out = new ArrayList<>();
        // findBelowMin dùng "IN (:ids)": danh sách rỗng lỗi cú pháp nên truyền một id giả khi lấy mọi kho
        Set<Integer> active = dao.activeWarehouseIds();
        for (StockBalanceRepository.BelowMinRow r : balances.findBelowMin(true, List.of(-1))) {
            if (!active.contains(r.getWarehouseId())) {
                continue; // kho tạm ngưng / đã đóng
            }
            out.add(new AlertCandidate("LOW_STOCK", r.getWarehouseId(), "PRODUCT", r.getProductId(),
                    r.getProductId(), "Tồn dưới ngưỡng: " + P + " tại kho " + wh.get(r.getWarehouseId()),
                    "Khả dụng " + r.getAvailable() + ", ngưỡng tối thiểu " + r.getMinStock() + ". Cần nhập thêm "
                            + (r.getMinStock() - r.getAvailable()) + ".",
                    STOCK_ROLES));
        }
        for (ReportSourceDao.HoldRow h : dao.expiringHolds(LocalDateTime.now(clock), holdWithinHours)) {
            String who = h.customerName() == null ? "" : " cho " + h.customerName();
            out.add(new AlertCandidate("HOLD_EXPIRING", h.warehouseId(), "HOLD", Math.toIntExact(h.id()),
                    h.productId(), "Giữ hàng sắp hết hạn: " + P + " tại kho " + h.warehouseCode(),
                    "Đang giữ " + h.qty() + who + ", hết hạn lúc " + h.expiresAt().format(TIME)
                            + ". Gia hạn hoặc lập phiếu xuất trước khi hệ thống tự nhả.",
                    HOLD_ROLES));
        }
        for (ReportSourceDao.TransferRow t : dao.overdueTransfers(transferOverdueDays)) {
            String msg = "Phiếu " + t.code() + " từ " + t.fromCode() + " đến " + t.toCode()
                    + (t.expectedDate() != null ? " dự kiến đến " + t.expectedDate() : " đã đi quá "
                            + transferOverdueDays + " ngày") + " nhưng chưa nhận.";
            out.add(transfer("TRANSFER_OVERDUE", t.toWarehouseId(), t, "Chuyển kho quá hạn: " + t.code(), msg));
            out.add(transfer("TRANSFER_OVERDUE", t.fromWarehouseId(), t, "Chuyển kho quá hạn: " + t.code(), msg));
        }
        for (ReportSourceDao.TransferRow t : dao.discrepancyTransfers()) {
            String msg = "Phiếu " + t.code() + " từ " + t.fromCode() + " đến " + t.toCode()
                    + " nhận sai lệch, cần xử lý (gửi bù / ghi mất / trả về kho đi).";
            out.add(transfer("TRANSFER_DISCREPANCY", t.toWarehouseId(), t, "Chuyển kho sai lệch: " + t.code(), msg));
            out.add(transfer("TRANSFER_DISCREPANCY", t.fromWarehouseId(), t, "Chuyển kho sai lệch: " + t.code(),
                    msg));
        }
        for (ReportSourceDao.TransferRow t : dao.pendingTransfers(pendingHours)) {
            out.add(new AlertCandidate("APPROVAL_PENDING", t.fromWarehouseId(), "TRANSFER", t.id(), null,
                    "Phiếu chuyển kho chờ duyệt: " + t.code(),
                    "Phiếu " + t.code() + " (" + t.fromCode() + " → " + t.toCode() + ") chờ duyệt quá "
                            + pendingHours + " giờ.",
                    APPROVER_ROLES));
        }
        for (ReportSourceDao.StocktakeRow s : dao.pendingStocktakes(pendingHours)) {
            out.add(new AlertCandidate("APPROVAL_PENDING", s.warehouseId(), "STOCKTAKE", s.id(), null,
                    "Phiếu kiểm kê chờ duyệt: " + s.code(),
                    "Phiếu kiểm kê " + s.code() + " tại kho " + s.warehouseCode() + " chờ duyệt quá " + pendingHours
                            + " giờ.",
                    APPROVER_ROLES));
        }
        return out;
    }

    private static AlertCandidate transfer(String type, Integer warehouseId, ReportSourceDao.TransferRow t,
            String title, String message) {
        return new AlertCandidate(type, warehouseId, "TRANSFER", t.id(), null, title, message, STOCK_ROLES);
    }
}
