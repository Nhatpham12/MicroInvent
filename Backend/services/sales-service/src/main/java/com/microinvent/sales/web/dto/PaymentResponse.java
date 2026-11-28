package com.microinvent.sales.web.dto;

import com.microinvent.sales.domain.Payment;
import java.math.BigDecimal;
import java.time.LocalDateTime;

public record PaymentResponse(Long id, Payment.RefType refType, Integer refId, Payment.Direction direction,
        BigDecimal amount, Payment.Method method, String bankRef, LocalDateTime paidAt, String note,
        Integer createdBy, LocalDateTime createdAt) {

    public static PaymentResponse of(Payment p) {
        return new PaymentResponse(p.getId(), p.getRefType(), p.getRefId(), p.getDirection(), p.getAmount(),
                p.getMethod(), p.getBankRef(), p.getPaidAt(), p.getNote(), p.getCreatedBy(), p.getCreatedAt());
    }
}
