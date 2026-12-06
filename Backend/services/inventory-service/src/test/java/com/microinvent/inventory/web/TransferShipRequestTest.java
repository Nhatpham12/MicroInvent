package com.microinvent.inventory.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.microinvent.inventory.web.dto.TransferShipRequest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class TransferShipRequestTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private int violations(String cost) {
        return validator.validate(new TransferShipRequest(null, null, new BigDecimal(cost), null)).size();
    }

    /** Cột shipping_cost là DECIMAL(18,2): giá trị không vừa phải bị chặn (400), không để DB báo lỗi (409). */
    @Test
    void shippingCostMustFitDecimal18x2() {
        assertThat(violations("9999999999999999.99")).isZero();
        assertThat(violations("0")).isZero();
        assertThat(violations("10000000000000000")).isEqualTo(1);
        assertThat(violations("1e20")).isEqualTo(1);
        assertThat(violations("0.001")).isEqualTo(1);
        assertThat(violations("-1")).isEqualTo(1);
    }
}
