package com.eventticketing.payment;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class FakePaymentGatewayTest {
    private final PaymentGateway gateway = new FakePaymentGateway();

    @Test
    void replayingARefundedChargeCannotCreateAnotherCharge() {
        var first = gateway.charge("buyer", BigDecimal.TEN, "booking-1-1");
        var other = gateway.charge("buyer", BigDecimal.TEN, "booking-2-1");
        assertThat(gateway.lookup("booking-1-1")).contains(first);
        gateway.refund(first.reference());
        gateway.refund(first.reference());

        assertThat(gateway.charge("buyer", BigDecimal.TEN, "booking-1-1")).isEqualTo(first);
        assertThat(gateway.lookup("booking-1-1")).isEmpty();
        assertThat(gateway.lookup("booking-2-1")).contains(other);
        assertThat(gateway.charge("buyer", BigDecimal.TEN, "booking-1-2").reference())
                .isNotEqualTo(first.reference());
    }
}
