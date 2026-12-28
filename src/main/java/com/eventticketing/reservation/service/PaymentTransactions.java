package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.EventStatus;
import com.eventticketing.common.exception.BusinessRuleException;
import com.eventticketing.common.exception.ConflictException;
import com.eventticketing.common.exception.ResourceNotFoundException;
import com.eventticketing.payment.PaymentResult;
import com.eventticketing.reservation.domain.Booking;
import com.eventticketing.reservation.domain.BookingSeat;
import com.eventticketing.reservation.domain.BookingSeatStatus;
import com.eventticketing.reservation.domain.BookingStatus;
import com.eventticketing.reservation.domain.Payment;
import com.eventticketing.reservation.domain.PaymentStatus;
import com.eventticketing.reservation.dto.PaymentResponse;
import com.eventticketing.reservation.repository.BookingRepository;
import com.eventticketing.reservation.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Clock;
import java.time.Instant;

/** Short payment state transitions. Provider calls belong in PaymentService, outside the transaction. */
@RequiredArgsConstructor
final class PaymentTransactions {
    private final BookingRepository bookingRepository;
    private final PaymentRepository paymentRepository;
    private final BookingLocks locks;
    private final TicketStock ticketStock;
    private final TicketIssuer ticketIssuer;
    private final Clock clock;

    /**
     * First step of payment: validates the hold and records a durable {@link Payment} in the
     * INITIATED state, then returns a snapshot so the gateway can be charged <em>outside</em> any
     * transaction. Reject another attempt until the prior outcome is known.
     */
    PaymentContext beginPayment(Long bookingId, String customerRef) {
        Booking booking = locks.getOwnedBookingForUpdate(bookingId, customerRef);
        Instant now = clock.instant();

        if (booking.getEvent().getStatus() == EventStatus.CANCELLED) {
            throw new BusinessRuleException("This event has been cancelled. Payment cannot be started.");
        }
        if (booking.getEvent().hasEnded(now)) {
            throw new BusinessRuleException("This event has ended. Payment cannot be started.");
        }
        if (booking.getStatus() != BookingStatus.PENDING_PAYMENT) {
            throw new BusinessRuleException(
                    "Booking is not awaiting payment (status " + booking.getStatus() + ").");
        }
        if (booking.isExpired(now)) {
            throw new BusinessRuleException("The hold has expired. Please start a new booking.");
        }

        ticketStock.verifyHold(booking);
        Payment payment = paymentRepository.findByBookingId(bookingId).orElseGet(() -> {
            Payment created = new Payment();
            created.setBooking(booking);
            created.setCustomerRef(booking.getCustomerRef());
            created.setAttempt(1);
            created.setIdempotencyKey(idempotencyKey(bookingId, 1));
            return created;
        });
        if (payment.getStatus() == PaymentStatus.SUCCEEDED) {
            throw new BusinessRuleException("This booking has already been paid.");
        }
        // An INITIATED payment is in doubt: the gateway may already hold a charge we never
        // recorded. Re-keying now would orphan it — reconciliation looks the charge up by the key
        // on this row, and the old one would be gone. Make the caller wait for that to settle.
        if (payment.getId() != null && payment.getStatus() != PaymentStatus.FAILED) {
            throw new ConflictException(
                    "A payment for this booking is already being processed. Check back shortly.");
        }
        // A terminal failure means the gateway has stored an outcome against the current key and
        // would replay it. Advance to a fresh key so this really is a new charge.
        if (payment.getStatus() == PaymentStatus.FAILED) {
            payment.setAttempt(payment.getAttempt() + 1);
            payment.setIdempotencyKey(idempotencyKey(bookingId, payment.getAttempt()));
            payment.setReference(null);
        }
        // Always re-read the amount: changeSeats can alter the total while the hold is pending, and
        // charging one figure while recording another would leave the audit trail disagreeing with
        // the money — and a provider reject the key/amount mismatch outright.
        payment.setAmount(booking.getTotalAmount());
        payment.setStatus(PaymentStatus.INITIATED);
        payment.setFailureReason(null);
        Payment saved;
        try {
            saved = paymentRepository.saveAndFlush(payment);
        } catch (DataIntegrityViolationException ex) {
            // Two concurrent pay() calls both saw "no payment yet"; the unique booking_id index
            // let exactly one through. Report the loser as a conflict rather than a 500 — the
            // winner's charge is already in flight under the same idempotency key.
            throw new ConflictException("A payment for this booking is already being processed.");
        }

        return new PaymentContext(saved.getId(), bookingId, booking.getCustomerRef(),
                saved.getAmount(), saved.getIdempotencyKey());
    }

    /**
     * One key per attempt. The provider replays a stored response for a repeated key, so this is
     * the boundary between "retry the same charge safely" and "make a genuinely new charge".
     */
    private String idempotencyKey(Long bookingId, int attempt) {
        return "booking-" + bookingId + "-" + attempt;
    }

    /**
     * Records the provider's reference the moment a charge comes back, in its own transaction.
     *
     * <p>Called between the charge and {@link #applyPaymentResult} because that method deliberately
     * rolls back when the hold has expired — any reference written there would be discarded along
     * with it. Persisting separately means reconciliation can refund by reference directly instead
     * of depending on an idempotency-key lookup, which providers only honour for a limited window.
     */
    void recordChargeIssued(Long paymentId, String reference) {
        if (reference == null) {
            return;
        }
        paymentRepository.findById(paymentId).ifPresent(payment -> {
            if (payment.getStatus() == PaymentStatus.INITIATED && payment.getReference() == null) {
                payment.setReference(reference);
            }
        });
    }

    /**
     * Final step of payment: records the gateway outcome and, on success, confirms the booking —
     * all in one transaction. If the charge succeeded but the hold no longer exists, the payment
     * is left INITIATED and an error is raised so reconciliation issues a refund.
     */
    PaymentResponse applyPaymentResult(Long paymentId, PaymentResult result) {
        locks.lockEventForPayment(paymentId);
        Instant now = clock.instant();
        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> ResourceNotFoundException.of("Payment", paymentId));
        Booking booking = bookingRepository.findByIdForUpdate(payment.getBooking().getId())
                .orElseThrow(() -> ResourceNotFoundException.of("Booking", payment.getBooking().getId()));

        // Idempotent: if already finalized, report the current state.
        if (payment.getStatus() == PaymentStatus.SUCCEEDED) {
            return paymentResponse(booking, true, "Payment already confirmed.");
        }
        if (payment.getStatus() == PaymentStatus.FAILED || payment.getStatus() == PaymentStatus.REFUNDED) {
            return paymentResponse(booking, false, "Payment was not successful.");
        }

        if (!result.success()) {
            payment.setStatus(PaymentStatus.FAILED);
            payment.setFailureReason(result.message());
            return paymentResponse(booking, false, "Payment failed: " + result.message());
        }

        if (booking.getEvent().getStatus() == EventStatus.CANCELLED) {
            throw new BusinessRuleException("The event was cancelled during payment. The charge will be refunded.");
        }
        if (booking.getStatus() != BookingStatus.PENDING_PAYMENT || booking.isExpired(now)) {
            // Charged, but the hold is gone. Leave INITIATED for the reconciler to refund.
            throw new BusinessRuleException(
                    "The hold expired during payment; the charge will be refunded shortly.");
        }

        confirmPaidBooking(booking, payment, result.reference(), now);
        return paymentResponse(booking, true, "Payment successful. Booking confirmed.");
    }

    void confirmPaidBooking(Booking booking, Payment payment, String reference, Instant now) {
        if (payment.getAmount().compareTo(booking.getTotalAmount()) != 0) {
            throw new ConflictException("The charged amount does not match the booking total; review is required.");
        }
        payment.setStatus(PaymentStatus.SUCCEEDED);
        payment.setReference(reference);
        booking.setStatus(BookingStatus.CONFIRMED);
        booking.setConfirmedAt(now);
        booking.setPaymentRef(reference);
        booking.heldTables().forEach(t -> t.setStatus(BookingSeatStatus.BOOKED));
        for (BookingSeat seat : booking.getBookingSeats()) {
            if (seat.getStatus() == BookingSeatStatus.HELD) {
                seat.setStatus(BookingSeatStatus.BOOKED);
            }
        }
        ticketIssuer.generateTickets(booking);
        maybeMarkSoldOut(booking.getEvent());
    }

    private PaymentResponse paymentResponse(Booking booking, boolean success, String message) {
        return new PaymentResponse(booking.getId(), booking.getStatus(), booking.getPaymentRef(), success, message);
    }

    private void maybeMarkSoldOut(Event event) {
        if (event.getStatus() != EventStatus.PUBLISHED) {
            return;
        }
        long confirmedUnits = bookingRepository.sumConfirmedQuantity(event.getId());
        // Hall capacity counts each chair once, plus chairless tables' guests and GA capacity.
        if (confirmedUnits >= event.getLayout().getCapacity()) {
            event.setStatus(EventStatus.SOLD_OUT);
        }
    }
}
