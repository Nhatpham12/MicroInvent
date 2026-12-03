package com.microinvent.sales.web.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.microinvent.sales.config.SalesTime;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAccessor;

/**
 * Đọc thời điểm: có múi giờ ({@code ...Z}, {@code ...+07:00}) thì đổi sang giờ Việt Nam; không có múi giờ thì
 * hiểu là giờ Việt Nam. Trước đây {@code 2026-11-28T20:00:00Z} bị bỏ "Z" và lưu thành 20:00 giờ VN (lệch 7 tiếng).
 */
public class VietnamLocalDateTimeDeserializer extends JsonDeserializer<LocalDateTime> {

    @Override
    public LocalDateTime deserialize(JsonParser p, DeserializationContext ctx) throws IOException {
        if (p.currentToken() != JsonToken.VALUE_STRING) {
            // object / mảng / số: không âm thầm hiểu thành "bây giờ"
            return (LocalDateTime) ctx.handleUnexpectedToken(LocalDateTime.class, p);
        }
        String text = p.getValueAsString();
        if (text == null || text.isBlank()) {
            return null;
        }
        String value = text.trim();
        try {
            TemporalAccessor parsed = DateTimeFormatter.ISO_DATE_TIME.parseBest(value, OffsetDateTime::from,
                    LocalDateTime::from);
            if (parsed instanceof OffsetDateTime odt) {
                return odt.atZoneSameInstant(SalesTime.ZONE).toLocalDateTime();
            }
            return (LocalDateTime) parsed;
        } catch (DateTimeParseException ex) {
            return (LocalDateTime) ctx.handleWeirdStringValue(LocalDateTime.class, value,
                    "Thời điểm phải theo ISO-8601, vd 2026-11-28T20:00:00 hoặc 2026-11-28T13:00:00Z");
        }
    }
}
