package com.microinvent.sales.web.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class VietnamLocalDateTimeDeserializerTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private LocalDateTime paidAt(String value) throws Exception {
        String json = "{\"refType\":\"EXPORT_SLIP\",\"refId\":1,\"direction\":\"IN\",\"amount\":1,"
                + "\"method\":\"CASH\",\"paidAt\":" + (value == null ? "null" : "\"" + value + "\"") + "}";
        return mapper.readValue(json, PaymentRequest.class).paidAt();
    }

    @Test
    void offsetIsConvertedToVietnamTime() throws Exception {
        assertThat(paidAt("2026-11-28T13:00:00Z")).isEqualTo(LocalDateTime.of(2026, 11, 28, 20, 0));
        assertThat(paidAt("2026-11-28T20:00:00+07:00")).isEqualTo(LocalDateTime.of(2026, 11, 28, 20, 0));
        assertThat(paidAt("2026-11-28T10:00:00-03:00")).isEqualTo(LocalDateTime.of(2026, 11, 28, 20, 0));
    }

    @Test
    void localTimeIsVietnamTimeAndBlankIsNull() throws Exception {
        assertThat(paidAt("2026-11-28T20:00:00")).isEqualTo(LocalDateTime.of(2026, 11, 28, 20, 0));
        assertThat(paidAt(null)).isNull();
        assertThat(paidAt(" ")).isNull();
    }

    @Test
    void garbageIsRejected() {
        assertThatThrownBy(() -> paidAt("28/11/2026")).isInstanceOf(InvalidFormatException.class);
    }

    @Test
    void objectArrayOrNumberIsRejectedNotTreatedAsNow() {
        for (String raw : new String[] {"{}", "[2026,11,29,10,0]", "1732850000"}) {
            String json = "{\"refType\":\"EXPORT_SLIP\",\"refId\":1,\"direction\":\"IN\",\"amount\":1,"
                    + "\"method\":\"CASH\",\"paidAt\":" + raw + "}";
            assertThatThrownBy(() -> mapper.readValue(json, PaymentRequest.class))
                    .isInstanceOf(com.fasterxml.jackson.databind.JsonMappingException.class);
        }
    }
}
