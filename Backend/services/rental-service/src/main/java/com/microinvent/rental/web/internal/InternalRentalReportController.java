package com.microinvent.rental.web.internal;

import com.microinvent.common.web.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * API nội bộ cho báo cáo cho thuê (report-service, API #66) và phần thuê chưa thu của báo cáo công nợ (#67). Chỉ đọc
 * rental_contracts / rental_items (nghiệp vụ thuê – mượn T41 của Quân ghi các bảng này).
 */
@Tag(name = "Internal – báo cáo cho thuê")
@RestController
@RequestMapping("/internal/rentals")
@Validated
public class InternalRentalReportController {

    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    /** Tình trạng theo SRS 3.7.3: đã trả hết, chưa trả (còn hạn), quá hạn chưa trả hết. */
    public enum ReturnState { RETURNED, NOT_RETURNED, OVERDUE }

    public record Item(Integer productId, String productCode, String productName, int qty, int returnedQty,
            BigDecimal dailyRate) {
    }

    /**
     * @param totalRent tiền thuê đã phát sinh tới hôm nay (giống {@code RentalContract#accruedRent}): phần đã chốt ở
     *        các lượt trả + phần chưa trả tính tới min(hôm nay, hạn trả)
     * @param outstanding tiền thuê + phạt chưa thu (≥ 0)
     */
    public record Contract(Integer id, String code, String rentalType, Integer warehouseId, Integer customerId,
            String customerName, LocalDate startDate, LocalDate dueDate, String status, ReturnState state,
            long overdueDays, BigDecimal depositAmount, BigDecimal totalRent, BigDecimal penaltyAmount,
            BigDecimal paidAmount, BigDecimal outstanding, String paymentStatus, List<Item> items) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public InternalRentalReportController(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
        this.clock = clock;
    }

    @Operation(summary = "Hợp đồng thuê / mượn (không tính đã hủy) kèm dòng hàng, tình trạng trả và tiền chưa thu. "
            + "warehouseIds = kho xuất trong phạm vi người xem (bỏ trống = mọi kho); from / to lọc theo ngày bắt đầu; "
            + "returnedFrom: hợp đồng đã trả hết chỉ lấy nếu bắt đầu từ ngày này (hợp đồng còn mở luôn lấy). "
            + "Mọi điều kiện lọc chạy trong SQL trước LIMIT")
    @GetMapping("/report")
    @Transactional(readOnly = true)
    public ApiResponse<List<Contract>> report(@RequestParam(required = false) List<Integer> warehouseIds,
            @RequestParam(required = false) String rentalType,
            @RequestParam(required = false) ReturnState state,
            @RequestParam(defaultValue = "false") boolean unpaidOnly,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate returnedFrom,
            @RequestParam(defaultValue = "1000") @Min(1) @Max(5000) int limit) {
        if (warehouseIds != null && warehouseIds.isEmpty()) {
            return ApiResponse.ok(List.of());
        }
        // cùng đồng hồ với RentalService (tiền thuê đã phát sinh tính tới hôm nay theo giờ Việt Nam)
        LocalDate today = LocalDate.now(clock.withZone(ZONE));
        return ApiResponse.ok(contracts(warehouseIds, rentalType, state, unpaidOnly, from, to, returnedFrom, limit,
                today));
    }

    /** Đã trả hết – phải giữ giống {@link #state}: trạng thái RETURNED, hoặc có dòng hàng và mọi dòng đã trả đủ. */
    static final String RETURNED_SQL = """
            (c.status = 'RETURNED'
             OR (EXISTS (SELECT 1 FROM rental_items ri WHERE ri.contract_id = c.id)
                 AND NOT EXISTS (SELECT 1 FROM rental_items ri WHERE ri.contract_id = c.id
                                    AND ri.returned_qty < ri.qty)))""";

    /**
     * Tiền thuê đã phát sinh tới :today – phải giữ giống {@code RentalContract#accruedRent}: total_rent chỉ là tiền đã
     * chốt ở các lượt trả (V4), phiếu còn mở cộng thêm (qty − returned_qty) × giá/ngày × số ngày từ ngày bắt đầu tới
     * min(:today, hạn trả), tối thiểu 1 ngày. Dùng cho cả cột tiền thuê và điều kiện unpaidOnly.
     */
    static final String ACCRUED_RENT_SQL = """
            (c.total_rent + CASE WHEN c.status IN ('ACTIVE', 'PARTIAL_RETURNED', 'OVERDUE')
                THEN COALESCE((SELECT SUM((ri.qty - ri.returned_qty) * ri.daily_rate)
                                 FROM rental_items ri WHERE ri.contract_id = c.id), 0)
                     * GREATEST(1, DATEDIFF(LEAST(:today, c.due_date), c.start_date))
                ELSE 0 END)""";

    List<Contract> contracts(Collection<Integer> warehouseIds, String rentalType, ReturnState state,
            boolean unpaidOnly, LocalDate from, LocalDate to, LocalDate returnedFrom, int limit, LocalDate today) {
        StringBuilder sql = new StringBuilder("""
                SELECT c.id, c.code, c.rental_type, c.warehouse_id, c.customer_id,
                       JSON_UNQUOTE(JSON_EXTRACT(c.customer_snapshot, '$.name')) AS customer_name,
                       c.start_date, c.due_date, c.status, c.deposit_amount,
                """ + ACCRUED_RENT_SQL + """
                       AS rent, c.penalty_amount, c.paid_amount, c.payment_status
                  FROM rental_contracts c
                 WHERE c.status <> 'CANCELLED'
                """);
        MapSqlParameterSource p = new MapSqlParameterSource();
        p.addValue("today", Date.valueOf(today));
        if (warehouseIds != null) {
            sql.append(" AND c.warehouse_id IN (:wh)");
            p.addValue("wh", warehouseIds);
        }
        if (rentalType != null) {
            sql.append(" AND c.rental_type = :type");
            p.addValue("type", rentalType);
        }
        if (unpaidOnly) {
            sql.append(" AND ").append(ACCRUED_RENT_SQL).append(" + c.penalty_amount > c.paid_amount");
        }
        if (from != null) {
            sql.append(" AND c.start_date >= :from");
            p.addValue("from", Date.valueOf(from));
        }
        if (to != null) {
            sql.append(" AND c.start_date <= :to");
            p.addValue("to", Date.valueOf(to));
        }
        // lọc tình trạng trong SQL (trước LIMIT) để hợp đồng cũ quá hạn không bị cắt mất
        if (state == ReturnState.RETURNED) {
            sql.append(" AND ").append(RETURNED_SQL);
        } else if (state != null) {
            sql.append(" AND NOT ").append(RETURNED_SQL)
                    .append(state == ReturnState.OVERDUE ? " AND c.due_date < :today" : " AND c.due_date >= :today");
        }
        if (returnedFrom != null) {
            sql.append(" AND (c.start_date >= :returnedFrom OR NOT ").append(RETURNED_SQL).append(")");
            p.addValue("returnedFrom", Date.valueOf(returnedFrom));
        }
        sql.append(" ORDER BY c.start_date DESC, c.id DESC LIMIT :limit");
        p.addValue("limit", limit);
        List<Object[]> heads = jdbc.query(sql.toString(), p, (rs, i) -> new Object[] {rs.getInt(1), rs.getString(2),
            rs.getString(3), rs.getInt(4), (Integer) rs.getObject(5, Integer.class), rs.getString(6),
            rs.getDate(7).toLocalDate(), rs.getDate(8).toLocalDate(), rs.getString(9), rs.getBigDecimal(10),
            rs.getBigDecimal(11), rs.getBigDecimal(12), rs.getBigDecimal(13), rs.getString(14)});
        if (heads.isEmpty()) {
            return List.of();
        }
        Map<Integer, List<Item>> items = items(heads.stream().map(h -> (Integer) h[0]).toList());
        List<Contract> out = new ArrayList<>();
        for (Object[] h : heads) {
            List<Item> lines = items.getOrDefault((Integer) h[0], List.of());
            out.add(contract(h, lines, today));
        }
        return out;
    }

    static Contract contract(Object[] h, List<Item> lines, LocalDate today) {
        String status = (String) h[8];
        LocalDate due = (LocalDate) h[7];
        ReturnState state = state(status, lines, due, today);
        long overdue = state == ReturnState.OVERDUE ? java.time.temporal.ChronoUnit.DAYS.between(due, today) : 0;
        BigDecimal rent = (BigDecimal) h[10];
        BigDecimal penalty = (BigDecimal) h[11];
        BigDecimal paid = (BigDecimal) h[12];
        return new Contract((Integer) h[0], (String) h[1], (String) h[2], (Integer) h[3], (Integer) h[4],
                (String) h[5], (LocalDate) h[6], due, status, state, overdue, (BigDecimal) h[9], rent, penalty, paid,
                rent.add(penalty).subtract(paid).max(BigDecimal.ZERO), (String) h[13], lines);
    }

    static ReturnState state(String status, List<Item> lines, LocalDate due, LocalDate today) {
        boolean allReturned = "RETURNED".equals(status)
                || (!lines.isEmpty() && lines.stream().allMatch(l -> l.returnedQty() >= l.qty()));
        if (allReturned) {
            return ReturnState.RETURNED;
        }
        return due.isBefore(today) ? ReturnState.OVERDUE : ReturnState.NOT_RETURNED;
    }

    private Map<Integer, List<Item>> items(List<Integer> contractIds) {
        record Row(Integer contractId, Item item) {
        }
        return jdbc.query("""
                SELECT contract_id, product_id, JSON_UNQUOTE(JSON_EXTRACT(product_snapshot, '$.code')),
                       JSON_UNQUOTE(JSON_EXTRACT(product_snapshot, '$.name')), qty, returned_qty, daily_rate
                  FROM rental_items
                 WHERE contract_id IN (:ids)
                 ORDER BY contract_id, id
                """, new MapSqlParameterSource("ids", contractIds), (rs, i) -> new Row(rs.getInt(1),
                new Item(rs.getInt(2), rs.getString(3), rs.getString(4), rs.getInt(5), rs.getInt(6),
                        rs.getBigDecimal(7)))).stream()
                .collect(Collectors.groupingBy(Row::contractId, Collectors.mapping(Row::item, Collectors.toList())));
    }
}
