package com.eventticketing.reservation.service;

import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.payment.PaymentGateway;
import com.eventticketing.payment.PaymentResult;
import com.eventticketing.reservation.dto.PaymentResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Orchestrates payment in short transactions, with gateway calls outside those transactions.
 *
 * <ol>
 *   <li>{@code beginPayment} (txn): validate the hold, persist a Payment as INITIATED with the
 *       key for this attempt.</li>
 *   <li>{@code charge} (no txn): call the gateway with that attempt's idempotency key.</li>
 *   <li>{@code recordChargeIssued} (txn): persist the provider reference immediately.</li>
 *   <li>{@code applyPaymentResult} (txn): record the outcome and confirm the booking.</li>
 *   <li>If the booking became unavailable during the charge, claim and issue its refund.</li>
 * </ol>
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final ReservationService reservationService;
    private final PaymentGateway paymentGateway;

    public PaymentService(ReservationService reservationService, PaymentGateway paymentGateway) {
        this.reservationService = reservationService;
        this.paymentGateway = paymentGateway;
    }

    public PaymentResponse pay(Long bookingId, String customerRef) {
        PaymentContext ctx = reservationService.beginPayment(bookingId, customerRef);

        PaymentResult result;
        try {
            result = paymentGateway.charge(ctx.customerRef(), ctx.amount(), ctx.idempotencyKey());
        } catch (RuntimeException ex) {
            // Charge outcome unknown; leave the payment INITIATED for reconciliation to resolve.
            log.warn("Charge call failed for payment {} (booking {}): {}",
                    ctx.paymentId(), bookingId, ex.getMessage());
            throw new BusinessRuleException(
                    "Payment is still processing. Please check the booking status shortly.");
        }

        // Commit the provider's reference before interpreting the outcome: applyPaymentResult
        // rolls back when the hold has lapsed, and a reference written inside it would be lost
        // exactly in the case where reconciliation needs it to issue a refund.
        if (result.success()) {
            reservationService.recordChargeIssued(ctx.paymentId(), result.reference());
        }

        try {
            return reservationService.applyPaymentResult(ctx.paymentId(), result);
        } catch (BusinessRuleException unavailable) {
            // The confirmation transaction has rolled back. Recheck eligibility under the
            // event lock and commit REFUND_PENDING before contacting the provider.
            if (!result.success()) throw unavailable;
            var decision = reservationService.reconcile(ctx.paymentId(), Optional.of(result));
            if (!decision.refundNeeded()) throw unavailable;
            refund(ctx.paymentId(), decision.reference());
            throw new BusinessRuleException("The booking is no longer available. Your payment was refunded.");
        }
    }

    private void refund(Long paymentId, String reference) {
        try {
            if (reference == null || reference.isBlank()) {
                throw new IllegalStateException("Missing charge reference");
            }
            paymentGateway.refund(reference);
            reservationService.markRefunded(paymentId, reference);
        } catch (RuntimeException ex) {
            // A timeout can mean the provider already processed the refund. Preserve the
            // claim for investigation and avoid issuing a second refund in this request.
            log.error("Refund could not be confirmed for payment {} ({})", paymentId, ex.getClass().getSimpleName());
            reservationService.recordReconcileFailure(paymentId, "Refund could not be confirmed.");
            throw new BusinessRuleException(
                    "The booking is unavailable and the refund is unconfirmed. Contact support with your booking number.");
        }
    }
}
