package com.microinvent.report.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.common.exception.ErrorCode;
import feign.FeignException;
import java.util.Arrays;
import java.util.Optional;

/**
 * Lỗi của service nguồn khi báo cáo gọi sang: lỗi 4xx do yêu cầu của người xem (vd tenant không tồn tại, kho ngoài
 * phạm vi) được trả lại đúng mã; chỉ lỗi 5xx / kết nối / cấu hình giữa các service (401, sai khóa nội bộ) mới thành
 * 503 SERVICE_UNAVAILABLE.
 */
final class SourceErrors {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private SourceErrors() {
    }

    /** Lỗi 4xx của người xem cần trả lại nguyên mã, hoặc rỗng nếu nên đổi thành 503. */
    static Optional<BusinessException> clientError(RuntimeException ex) {
        if (ex instanceof BusinessException be) {
            return be.getCode() == ErrorCode.SERVICE_UNAVAILABLE ? Optional.empty() : Optional.of(be);
        }
        if (!(ex instanceof FeignException fe) || fe.status() < 400 || fe.status() >= 500 || fe.status() == 401) {
            return Optional.empty();
        }
        try {
            JsonNode error = MAPPER.readTree(fe.contentUTF8()).path("error");
            String code = error.path("code").asText("");
            Optional<ErrorCode> errorCode = Arrays.stream(ErrorCode.values()).filter(c -> c.name().equals(code))
                    .findFirst();
            if (errorCode.isEmpty() || errorCode.get() == ErrorCode.INTERNAL_KEY_INVALID
                    || errorCode.get().status().is5xxServerError()) {
                return Optional.empty();
            }
            return Optional.of(new BusinessException(errorCode.get(),
                    error.path("message").asText(errorCode.get().defaultMessage())));
        } catch (Exception parse) {
            return Optional.empty();
        }
    }
}
