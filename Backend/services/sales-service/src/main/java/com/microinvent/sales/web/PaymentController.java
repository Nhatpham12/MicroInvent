package com.microinvent.sales.web;

import com.microinvent.common.security.RequireRoles;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.common.web.PageRequests;
import com.microinvent.common.web.PageResponse;
import com.microinvent.sales.domain.Payment;
import com.microinvent.sales.service.PaymentService;
import com.microinvent.sales.web.dto.PaymentRequest;
import com.microinvent.sales.web.dto.PaymentResponse;
import com.microinvent.sales.web.dto.PaymentResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.Set;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Thanh toán (SRS 3.7.4) – sheet API Nhật #59 (kể cả SALES thu tiền phiếu bán), #60 (ACCOUNTANT, MANAGER, ADMIN). */
@Tag(name = "Thanh toán")
@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private static final Set<String> SORTABLE = Set.of("id", "paidAt", "amount", "createdAt");
    private static final Sort DEFAULT_SORT = Sort.by(Sort.Direction.DESC, "paidAt", "id");

    private final PaymentService service;

    public PaymentController(PaymentService service) {
        this.service = service;
    }

    @Operation(summary = "Ghi nhận thanh toán / hoàn tiền / trừ cọc cho phiếu bán; trả NCC cho phiếu nhập; hoàn tiền "
            + "khách theo phiếu đổi trả (SALES_RETURN, chỉ OUT, tổng ≤ refundAmount). Header Idempotency-Key (khuyên dùng): gửi lại cùng key trả lại thanh toán đã ghi, không ghi lần 2")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @RequireRoles({"ADMIN", "ACCOUNTANT", "MANAGER", "SALES"})
    public ApiResponse<PaymentResult> create(@Valid @RequestBody PaymentRequest req,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return ApiResponse.ok(service.create(req, idempotencyKey));
    }

    @Operation(summary = "Lịch sử thanh toán (?refType&refId, chiều, hình thức, khoảng ngày)")
    @GetMapping
    @RequireRoles({"ADMIN", "ACCOUNTANT", "MANAGER"})
    public ApiResponse<PageResponse<PaymentResponse>> list(@RequestParam(required = false) Payment.RefType refType,
            @RequestParam(required = false) Integer refId,
            @RequestParam(required = false) Payment.Direction direction,
            @RequestParam(required = false) Payment.Method method,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String sort) {
        return ApiResponse.ok(service.list(refType, refId, direction, method, from, to,
                PageRequests.of(page, size, sort, SORTABLE, DEFAULT_SORT)));
    }
}
