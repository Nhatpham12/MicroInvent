package com.microinvent.sales.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.microinvent.common.exception.ErrorCode;
import feign.Request;
import feign.Response;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DownstreamErrorDecoderTest {

    private final DownstreamErrorDecoder decoder = new DownstreamErrorDecoder(new ObjectMapper());

    @Test
    void keepsBusinessErrorCodeOfTargetService() {
        assertThat(decoder.decode("m", response(409, "STOCK_NOT_ENOUGH"))).extracting("code")
                .isEqualTo(ErrorCode.STOCK_NOT_ENOUGH);
        assertThat(decoder.decode("m", response(403, "WAREHOUSE_FORBIDDEN"))).extracting("code")
                .isEqualTo(ErrorCode.WAREHOUSE_FORBIDDEN);
    }

    @Test
    void internalAuthErrorsAreServerSideNotUserErrors() {
        assertThat(decoder.decode("m", response(403, "INTERNAL_KEY_INVALID"))).extracting("code")
                .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
        assertThat(decoder.decode("m", response(401, "UNAUTHORIZED"))).extracting("code")
                .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
        assertThat(decoder.decode("m", response(500, "INTERNAL_ERROR"))).extracting("code")
                .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
    }

    private static Response response(int status, String code) {
        String body = "{\"success\":false,\"error\":{\"code\":\"" + code + "\",\"message\":\"x\"}}";
        return Response.builder().status(status).headers(Map.of())
                .request(Request.create(Request.HttpMethod.POST, "/internal/stock/reserve", Map.of(), null,
                        StandardCharsets.UTF_8, null))
                .body(body, StandardCharsets.UTF_8).build();
    }
}
