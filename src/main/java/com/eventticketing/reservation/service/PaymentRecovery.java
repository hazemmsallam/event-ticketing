package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import com.eventticketing.payment.PaymentResult;
import com.eventticketing.reservation.config.ReservationProperties;
import com.eventticketing.reservation.domain.Booking;
import com.eventticketing.reservation.domain.BookingStatus;
import com.eventticketing.reservation.domain.Payment;
import com.eventticketing.reservation.domain.PaymentStatus;
import com.eventticketing.reservation.repository.BookingRepository;
import com.eventticketing.reservation.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Retry, operator review and recovery decisions. Does not contact or schedule a gateway. */
@RequiredArgsConstructor
final class PaymentRecovery {
    private static final Logger log = LoggerFactory.getLogger(PaymentRecovery.class);
    /** Failed reconciliation attempts before a payment is parked for an operator. */
    private static final int MAX_RECONCILE_ATTEMPTS = 6;
    private static final Duration RECONCILE_BASE_BACKOFF = Duration.ofSeconds(30);
    private static final Duration MAX_RECONCILE_BACKOFF = Duration.ofHours(1);
    /** Bounds one tick, so a backlog can never pull an unbounded set into memory. */
    private static final int RECONCILE_BATCH_SIZE = 200;

    private final PaymentRepository paymentRepository;
    private final BookingRepository bookingRepository;
    private final ReservationProperties properties;
    private final BookingLocks locks;
    private final PaymentTransactions payments;
    private final Clock clock;

    /** In-doubt payments (INITIATED and untouched for a while) that need reconciling. */
    List<PaymentSummary> findPaymentsToReconcile() {
        Instant now = clock.instant();
        // The existing repository cutoff excludes retries within the last hour.
        // The per-attempt guard below only applies to the candidates returned by that query.
        List<Payment> candidates = paymentRepository.findReconciliationQueue(
                now.minus(properties.reconcileAfter()),
                now.minus(MAX_RECONCILE_BACKOFF),
                PageRequest.of(0, RECONCILE_BATCH_SIZE));

        return candidates.stream()
                .filter(p -> isDueForRetry(p, now))
                .map(p -> new PaymentSummary(p.getId(), p.getIdempotencyKey()))
                .toList();
    }

    /** Exponential backoff: 30s, 1m, 2m, 4m… capped, so transients recover without hammering. */
    private boolean isDueForRetry(Payment payment, Instant now) {
        if (payment.getLastReconcileAt() == null) {
            return true;
        }
        long seconds = Math.min(
                RECONCILE_BASE_BACKOFF.getSeconds() * (1L << Math.min(payment.getReconcileAttempts(), 12)),
                MAX_RECONCILE_BACKOFF.getSeconds());
        return payment.getLastReconcileAt().plusSeconds(seconds).isBefore(now);
    }

    /**
     * Records that reconciliation could not resolve a payment, and dead-letters it once it has
     * failed too often.
     *
     * <p>Runs in its own transaction because the attempt that failed has already rolled back —
     * which is precisely why the row's {@code updated_at} never moved and it was retried forever.
     * Parking it in {@link PaymentStatus#NEEDS_REVIEW} removes it from the queue so a broken
     * record stops delaying the healthy in-doubt payments behind it.
     */
    void recordReconcileFailure(Long paymentId, String error) {
        paymentRepository.findById(paymentId).ifPresent(payment -> {
            boolean stillOurs = payment.getStatus() == PaymentStatus.INITIATED
                    || payment.getStatus() == PaymentStatus.REFUND_PENDING;
            if (!stillOurs) {
                return; // resolved by another run in the meantime
            }
            payment.setReconcileAttempts(payment.getReconcileAttempts() + 1);
            payment.setLastReconcileAt(clock.instant());
            payment.setLastReconcileError(truncate(error));
            if (payment.getReconcileAttempts() >= MAX_RECONCILE_ATTEMPTS) {
                payment.setStatus(PaymentStatus.NEEDS_REVIEW);
                log.error("Payment {} dead-lettered after {} failed reconciliations: {}",
                        paymentId, payment.getReconcileAttempts(), payment.getLastReconcileError());
            }
        });
    }

    private String truncate(String value) {
        if (value == null) {
            return "Unknown error";
        }
        return value.length() <= 500 ? value : value.substring(0, 497) + "...";
    }

    // ------------------------------------------------------- dead letter operations

    /** How many payments are parked for an operator. Alert on any non-zero value. */
    long countPaymentsNeedingReview() {
        return paymentRepository.countByStatus(PaymentStatus.NEEDS_REVIEW);
    }

    List<PaymentReviewItem> listPaymentsNeedingReview() {
        return paymentRepository.findByStatusOrderByUpdatedAtDesc(PaymentStatus.NEEDS_REVIEW).stream()
                .map(PaymentReviewItem::from)
                .toList();
    }

    /**
     * Returns a dead-lettered payment to the reconciliation queue — used after an operator has
     * fixed the underlying cause (credentials, provider outage, a data problem).
     *
     * <p>The attempt counter is cleared so the row gets a full budget again; leaving it would send
     * the payment straight back to {@code NEEDS_REVIEW} on the first hiccup.
     */
    void requeueForReconciliation(Long paymentId) {
        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> ResourceNotFoundException.of("Payment", paymentId));
        if (payment.getStatus() != PaymentStatus.NEEDS_REVIEW) {
            throw new BusinessRuleException(
                    "Only a payment awaiting review can be requeued (status " + payment.getStatus() + ").");
        }
        payment.setStatus(PaymentStatus.INITIATED);
        payment.setReconcileAttempts(0);
        payment.setLastReconcileAt(null);
        payment.setLastReconcileError(null);
        log.info("Payment {} requeued for reconciliation by an operator.", paymentId);
    }

    /**
     * Resolves one in-doubt payment given what the gateway reports. Confirms the booking if the
     * charge succeeded and the hold still stands; signals a refund if the charge succeeded but the
     * seats are gone; marks the payment FAILED if no charge ever happened.
     */
    ReconcileOutcome reconcile(Long paymentId, Optional<PaymentResult> gatewayResult) {
        locks.lockEventForPayment(paymentId);
        Instant now = clock.instant();
        Payment payment = paymentRepository.findById(paymentId).orElse(null);
        if (payment == null) {
            return ReconcileOutcome.NONE;
        }
        // Resume a refund that was already decided and claimed but never confirmed — the worker
        // that owned it died between calling the provider and recording the result. Re-issuing is
        // safe: the refund carries the same reference, and the provider is idempotent on it.
        if (payment.getStatus() == PaymentStatus.REFUND_PENDING) {
            return ReconcileOutcome.refund(payment.getReference());
        }
        if (payment.getStatus() != PaymentStatus.INITIATED) {
            return ReconcileOutcome.NONE;
        }

        if (gatewayResult.isEmpty() || !gatewayResult.get().success()) {
            payment.setStatus(PaymentStatus.FAILED);
            payment.setFailureReason("No successful charge found during reconciliation.");
            return ReconcileOutcome.NONE;
        }

        String reference = gatewayResult.get().reference();
        Booking booking = bookingRepository.findByIdForUpdate(payment.getBooking().getId())
                .orElseThrow(() -> ResourceNotFoundException.of("Booking", payment.getBooking().getId()));
        if (booking.getStatus() == BookingStatus.CONFIRMED) {
            payment.setStatus(PaymentStatus.SUCCEEDED);
            payment.setReference(reference);
            return ReconcileOutcome.NONE;
        }
        if (booking.getStatus() == BookingStatus.PENDING_PAYMENT && !booking.isExpired(now)
                && booking.getEvent().getStatus() != EventStatus.CANCELLED) {
            payments.confirmPaidBooking(booking, payment, reference, now);
            return ReconcileOutcome.NONE;
        }
        // Charged, but the hold is gone (expired/cancelled) — a refund is owed. Claim it inside
        // this transaction before returning the instruction, so no other replica and no later tick
        // can decide the same refund and issue it twice.
        payment.setStatus(PaymentStatus.REFUND_PENDING);
        payment.setReference(reference);
        return ReconcileOutcome.refund(reference);
    }

    void markRefunded(Long paymentId, String reference) {
        paymentRepository.findById(paymentId).ifPresent(payment -> {
            // Only the claim can be completed. Anything else means another worker already
            // finished this refund, so recording it again would be a lie about a second refund.
            if (payment.getStatus() != PaymentStatus.REFUND_PENDING) {
                return;
            }
            payment.setStatus(PaymentStatus.REFUNDED);
            payment.setReference(reference);
            payment.setFailureReason("Refunded: the hold was no longer valid when payment settled.");
        });
    }
}
