package com.microinvent.report.messaging;

import java.math.BigDecimal;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Đọc giá trị trong payload event một cách chặt chẽ: số sai kiểu / tràn / có phần lẻ thì ném
 * {@link IllegalArgumentException} để event vào DLQ, không âm thầm ghi số sai vào báo cáo.
 */
public final class EventValues {

    /** processed_events.event_id VARCHAR(100). */
    public static final int MAX_EVENT_ID = 100;
    /** Cột tiền DECIMAL(18,2): tối đa 16 chữ số phần nguyên. */
    static final int MONEY_INT_DIGITS = 16;
    /** Đơn giá / giá vốn có tối đa 6 chữ số lẻ (làm tròn về 2 sau khi nhân). */
    static final int MONEY_MAX_SCALE = 6;

    private EventValues() {
    }

    /**
     * Ghi eventId vào processed_events trong transaction hiện tại. Không dùng INSERT IGNORE: IGNORE cắt eventId dài
     * còn 100 ký tự, 2 event khác nhau có thể bị coi là trùng.
     *
     * @return false nếu event đã xử lý trước đó
     */
    public static boolean markProcessed(JdbcTemplate jdbc, String eventId) {
        if (eventId == null || eventId.isBlank() || eventId.length() > MAX_EVENT_ID) {
            throw new IllegalArgumentException("eventId rỗng hoặc dài quá " + MAX_EVENT_ID + " ký tự");
        }
        try {
            jdbc.update("INSERT INTO processed_events (event_id) VALUES (?)", eventId);
            return true;
        } catch (DuplicateKeyException ex) {
            return false; // MySQL chỉ hủy câu lệnh lỗi, transaction vẫn dùng tiếp được
        }
    }

    /** Số nguyên kiểu int; null nếu không có. 1.5, 3 tỷ, "abc" → lỗi. */
    public static Integer toInt(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Integer i) {
            return i;
        }
        String s = v.toString().trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            BigDecimal d = new BigDecimal(s);
            if (d.precision() - d.scale() > 10 || d.scale() > 10) {
                throw new ArithmeticException("ngoài khoảng");
            }
            return d.intValueExact();
        } catch (NumberFormatException | ArithmeticException ex) {
            throw new IllegalArgumentException("Không phải số nguyên hợp lệ: " + abbreviate(s), ex);
        }
    }

    /** Số tiền; null → 0. Quá 16 chữ số phần nguyên hoặc quá 6 chữ số lẻ → lỗi (chặn cả "1e400000000"). */
    public static BigDecimal money(Object v) {
        if (v == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal b;
        try {
            b = v instanceof BigDecimal d ? d : new BigDecimal(v.toString().trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Số tiền không hợp lệ: " + abbreviate(String.valueOf(v)), ex);
        }
        if (b.signum() == 0) {
            return BigDecimal.ZERO; // "0e-400000000" cũng là 0, bỏ số mũ lạ
        }
        // precision/scale chỉ đọc thuộc tính, không dựng số lớn → kiểm tra trước khi nhân / setScale
        if (b.precision() - b.scale() > MONEY_INT_DIGITS || b.scale() > MONEY_MAX_SCALE) {
            throw new IllegalArgumentException("Số tiền ngoài khoảng cho phép: " + abbreviate(String.valueOf(v)));
        }
        return b;
    }

    private static String abbreviate(String s) {
        return s.length() <= 40 ? s : s.substring(0, 40) + "…";
    }
}
