package com.eventticketing.reservation.service;

import com.eventticketing.payment.PaymentResult;
import com.eventticketing.reservation.dto.PaymentResponse;

import java.util.Optional;

/**
 * Transactional steps required by the checkout orchestrator.
 * Calling the provider between these steps must not hold any database locks.
 */
public interface PaymentOperations {
    PaymentContext beginPayment(Long bookingId, String customerRef);

    void recordChargeIssued(Long paymentId, String reference);

    PaymentResponse applyPaymentResult(Long paymentId, PaymentResult result);

    ReconcileOutcome reconcile(Long paymentId, Optional<PaymentResult> gatewayResult);

    void markRefunded(Long paymentId, String reference);

    void recordReconcileFailure(Long paymentId, String error);
}
