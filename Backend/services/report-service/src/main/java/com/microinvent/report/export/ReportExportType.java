package com.microinvent.report.export;

import com.microinvent.common.context.UserContext;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Báo cáo xuất được ra file (API #74). Vai trò được xuất = vai trò được xem báo cáo tương ứng ở ReportController.
 *
 * @param slug tiền tố tên file tải về (ASCII)
 */
public enum ReportExportType {
    INVENTORY("Báo cáo tồn kho", "bao-cao-ton-kho", false),
    IMPORT_EXPORT("Báo cáo nhập / xuất", "bao-cao-nhap-xuat", true),
    REVENUE("Báo cáo doanh thu", "bao-cao-doanh-thu", true),
    PROFIT("Báo cáo lợi nhuận", "bao-cao-loi-nhuan", true),
    RENTALS("Báo cáo cho thuê / mượn", "bao-cao-cho-thue", true),
    DEBTS("Báo cáo công nợ", "bao-cao-cong-no", true),
    WAREHOUSE_COMPARE("So sánh kho", "so-sanh-kho", true),
    TRANSFERS("Báo cáo điều chuyển kho", "bao-cao-dieu-chuyen", true);


    private final String title;
    private final String slug;
    /** true = báo cáo tài chính / vận hành: chỉ ADMIN, MANAGER, ACCOUNTANT; false = mọi người đã đăng nhập. */
    private final boolean finance;

    ReportExportType(String title, String slug, boolean finance) {
        this.title = title;
        this.slug = slug;
        this.finance = finance;
    }

    static final Set<String> FINANCE_ROLES = Set.of("ADMIN", "MANAGER", "ACCOUNTANT");

    public String title() {
        return title;
    }

    public String slug() {
        return slug;
    }

    public boolean allowed(UserContext user) {
        return !finance || FINANCE_ROLES.stream().anyMatch(user::hasRole);
    }

    /** Nhận cả dạng inventory, import-export, warehouses/compare… */
    public static ReportExportType parse(String value) {
        if (value != null) {
            String v = value.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace('/', '_');
            if (v.equals("WAREHOUSES_COMPARE") || v.equals("COMPARE")) {
                return WAREHOUSE_COMPARE;
            }
            for (ReportExportType t : values()) {
                if (t.name().equals(v)) {
                    return t;
                }
            }
        }
        throw new BusinessException(ErrorCode.VALIDATION_ERROR, "reportType phải là một trong: "
                + Arrays.stream(values()).map(t -> t.name().toLowerCase(Locale.ROOT).replace('_', '-'))
                        .collect(Collectors.joining(", ")));
    }
}
